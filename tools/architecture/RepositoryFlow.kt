import com.tngtech.archunit.core.domain.JavaClass
import org.jetbrains.org.objectweb.asm.ClassReader
import org.jetbrains.org.objectweb.asm.Handle
import org.jetbrains.org.objectweb.asm.Opcodes
import org.jetbrains.org.objectweb.asm.tree.ClassNode
import org.jetbrains.org.objectweb.asm.tree.InvokeDynamicInsnNode
import org.jetbrains.org.objectweb.asm.tree.MethodInsnNode

private data class Call(val owner: String, val name: String, val desc: String, val command: String? = null) {
    val key get() = "$owner.$name"
}

private fun readClass(type: JavaClass): ClassNode {
    val node = ClassNode()
    type.source.get().uri.toURL().openStream().use {
        ClassReader(it.readBytes()).accept(node, ClassReader.SKIP_FRAMES)
    }
    return node
}

private fun execution(handler: JavaClass): List<Call> {
    val node = readClass(handler)
    val calls = mutableListOf<Call>()
    val active = mutableSetOf<Call>()
    fun visit(call: Call) {
        if (call.owner != handler.name) {
            calls.add(call)
            return
        }
        if (!active.add(call)) return
        val method = node.methods.singleOrNull { it.name == call.name && it.desc == call.desc } ?: return
        val targets = commandTargets(node.name, method)
        for (insn in method.instructions) {
            when (insn) {
                is MethodInsnNode -> visit(Call(insn.owner.replace('/', '.'), insn.name, insn.desc, targets[insn]))
                is InvokeDynamicInsnNode -> for (handle in insn.bsmArgs.filterIsInstance<Handle>()) {
                    visit(Call(handle.owner.replace('/', '.'), handle.name, handle.desc))
                }
            }
        }
        active.remove(call)
    }
    for (method in node.methods.filter { it.name == "execute" && it.access and Opcodes.ACC_BRIDGE == 0 }) visit(Call(handler.name, method.name, method.desc))
    return calls
}

fun verifyRepositoryFlow(classes: Collection<JavaClass>, actions: Set<String>, errors: MutableSet<String>) {
    val repositories = classes.filter { it.isInterface && ".domain." in it.name && it.name.endsWith("Repository") }
        .associateBy { it.name }
    val handlers = classes.filter { ".application.command." in it.name && it.simpleName.endsWith("CommandHandler") }
    val traces = handlers.associate { it.name to execution(it) }
    val writers = traces.filterValues { calls -> calls.any { it.key in actions } }.keys
    val delegation = traces.mapValues { (name, calls) ->
        calls.mapNotNull { it.command }.mapNotNull { message ->
            val target = message + "Handler"
            if (target !in traces) errors.add("command-target: $name -> $message")
            target.takeIf { it in traces }
        }.toSet()
    }
    rejectCycles(delegation, errors)
    val verified = writers.toMutableSet()
    do {
        val previous = verified.size
        for ((name, targets) in delegation) {
            if (targets.any { it in verified }) verified.add(name)
        }
    } while (previous != verified.size)
    for (handler in handlers) {
        val calls = traces.getValue(handler.name)
        val behavior = calls.withIndex().filter { it.value.key in actions }
        if (handler.name !in verified) errors.add("command-domain: ${handler.name}")
        for ((position, write) in calls.withIndex()) {
            if (write.owner !in repositories || !write.name.startsWith("save")) continue
            val aggregate = write.owner.removeSuffix("Repository")
            if (behavior.none { it.index < position && it.value.owner.substringBefore('$') == aggregate }) {
                errors.add("command-write-order: ${handler.name} -> ${write.key}")
            }
        }
        for ((position, action) in behavior) {
            val aggregate = action.owner.substringBefore('$')
            val repository = aggregate + "Repository"
            val type = "L" + aggregate.replace('.', '/') + ";"
            if (action.owner == aggregate && calls.take(position).none {
                    it.owner == repository && !it.name.startsWith("save") && repositories[repository]?.methods?.any { method ->
                        method.name == it.name && method.descriptor == it.desc &&
                            aggregate in method.returnType.allInvolvedRawTypes.map { t -> t.name }
                    } == true
                }) errors.add("command-load: ${handler.name} -> ${action.key}")
            if (repository !in repositories || calls.drop(position + 1).none {
                    it.owner == repository && it.name.startsWith("save") && type in it.desc.substringBefore(')')
                }) errors.add("command-save: ${handler.name} -> ${action.key}")
        }
    }
    for (caller in classes) {
        verifyPersistenceWrites(caller, repositories.keys, errors)
        for (call in caller.methodCallsFromSelf) {
            if (!call.target.name.startsWith("save")) continue
            val target = call.target.owner
            val repository = repositories[target.name] ?: target.allRawInterfaces.firstOrNull { it.name in repositories } ?: continue
            if (caller !in handlers || caller.name.substringBefore(".application.") != repository.name.substringBefore(".domain.")) {
                errors.add("repository-write: ${caller.name} -> ${repository.name}")
            }
        }
    }
    println("명령 처리기 ${handlers.size}개, 직접 쓰기 ${writers.size}개, 명령 위임 ${verified.size - writers.size}개")
}

private val journalTables = mapOf(
    "stayready.delivery.infrastructure.JdbcEventStore" to setOf("event_outbox", "subscriber_receipt", "subscriber_retry"),
    "stayready.reporting.infrastructure.JdbcReservationHistory" to setOf("reservation_history"),
)

private val mutation = Regex(
    """(?i)^\s*(?:insert(?:\s+ignore)?\s+into|replace\s+into|update|delete\s+from)\s+`?(\w+)"""
)

private fun verifyPersistenceWrites(
    owner: JavaClass,
    repositories: Set<String>,
    errors: MutableSet<String>,
) {
    if (owner.allRawInterfaces.any { it.name in repositories }) return
    val allowed = journalTables[owner.name].orEmpty()
    for (call in owner.methodCallsFromSelf) {
        val target = call.target.owner.name
        val method = call.target.name
        val writes = when {
            target.startsWith("org.springframework.jdbc.") || target.startsWith("java.sql.") ->
                method in setOf("update", "batchUpdate", "execute", "executeUpdate", "executeLargeUpdate", "executeBatch")
            target.startsWith("jakarta.persistence.") || target.startsWith("org.hibernate.") ->
                method in setOf("persist", "merge", "remove", "executeUpdate", "save", "delete")
            else -> false
        }
        if (writes && allowed.isEmpty()) errors.add("direct-write: ${owner.name} -> $target.$method")
    }
    if (".infrastructure." !in owner.name) return
    val node = readClass(owner)
    for (method in node.methods) {
        for (constant in method.instructions.filterIsInstance<org.jetbrains.org.objectweb.asm.tree.LdcInsnNode>()) {
            val sql = constant.cst as? String ?: continue
            val table = mutation.find(sql)?.groupValues?.get(1)?.lowercase() ?: continue
            if (table !in allowed) errors.add("direct-sql: ${owner.name} -> $table")
        }
    }
}
