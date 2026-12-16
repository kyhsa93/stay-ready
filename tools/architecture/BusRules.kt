import com.tngtech.archunit.core.domain.JavaClass
import org.jetbrains.org.objectweb.asm.Opcodes
import org.jetbrains.org.objectweb.asm.Type
import org.jetbrains.org.objectweb.asm.tree.AbstractInsnNode
import org.jetbrains.org.objectweb.asm.tree.MethodInsnNode
import org.jetbrains.org.objectweb.asm.tree.MethodNode
import org.jetbrains.org.objectweb.asm.tree.TypeInsnNode
import org.jetbrains.org.objectweb.asm.tree.analysis.Analyzer
import org.jetbrains.org.objectweb.asm.tree.analysis.BasicInterpreter
import org.jetbrains.org.objectweb.asm.tree.analysis.BasicValue

private const val adapter = "stayready.platform.infrastructure.bus"
private val contracts = setOf("CommandHandler", "QueryHandler", "EventHandler").map { "$BUS_PACKAGE.$it" }.toSet()
private val buses = setOf("CommandBus", "QueryBus", "EventBus").map { "$BUS_PACKAGE.$it" }.toSet()

fun checkBusBoundary(type: JavaClass, errors: MutableSet<String>) {
    val owner = type.name.substringBefore('$')
    val packageName = type.packageName
    val adapterClass = packageName == adapter
    for (dependency in type.directDependenciesFromSelf) {
        val target = dependency.targetClass
        val name = target.name
        if (name != owner && target.allRawInterfaces.any { it.name in contracts } && !target.isInterface) {
            errors.add("handler-reference: $owner -> $name")
        }
        if (name == "org.springframework.context.ApplicationEventPublisher") errors.add("event-bus-bypass: $owner")
        val roles = target.allRawInterfaces.map { it.name } + name
        if (roles.any { it in buses }) {
            if (".domain." in owner) errors.add("domain-bus: $owner -> $name")
            if (".application.command." in owner && "$BUS_PACKAGE.QueryBus" in roles) errors.add("command-query-bus: $owner")
            if (".application.query." in owner && "$BUS_PACKAGE.CommandBus" in roles) errors.add("query-command-bus: $owner")
        }
    }
    if (adapterClass) return
    val inputs = type.fields.map { it.type } + type.constructors.flatMap { it.parameterTypes } +
        type.methods.flatMap { it.parameterTypes }
    if (inputs.any { arg -> arg.allInvolvedRawTypes.any { it.name in contracts } }) errors.add("handler-injection: $owner")
    for (call in type.methodCallsFromSelf) {
        if (call.target.owner.name in contracts && call.target.name in setOf("handle", "execute")) {
            errors.add("handler-call: $owner -> ${call.target.fullName}")
        }
    }
}

private class CommandTypes : BasicInterpreter(Opcodes.ASM9) {
    override fun newValue(type: Type?): BasicValue? =
        if (type?.sort == Type.OBJECT) BasicValue(type) else super.newValue(type)

    override fun unaryOperation(insn: AbstractInsnNode, value: BasicValue): BasicValue? {
        if (insn.opcode == Opcodes.CHECKCAST && insn is TypeInsnNode &&
            insn.desc.replace('/', '.') == "$BUS_PACKAGE.Command") return value
        return super.unaryOperation(insn, value)
    }
}

fun commandTargets(owner: String, method: MethodNode): Map<MethodInsnNode, String> {
    val dispatches = method.instructions.filterIsInstance<MethodInsnNode>().filter {
        it.owner.replace('/', '.') == "$BUS_PACKAGE.CommandBus" && it.name == "execute"
    }
    if (dispatches.isEmpty()) return emptyMap()
    val frames = Analyzer(CommandTypes()).analyze(owner, method)
    return dispatches.associateWith { call ->
        val frame = frames[method.instructions.indexOf(call)]
        frame?.getStack(frame.stackSize - 1)?.type?.className ?: "?"
    }
}

fun rejectCycles(edges: Map<String, Set<String>>, errors: MutableSet<String>) {
    val completed = mutableSetOf<String>()
    val path = linkedSetOf<String>()
    fun visit(name: String) {
        if (name in completed) return
        if (!path.add(name)) {
            errors.add("command-cycle: " + (path.dropWhile { it != name } + name).joinToString(" -> "))
            return
        }
        for (next in edges[name].orEmpty()) visit(next)
        path.remove(name)
        completed.add(name)
    }
    edges.keys.forEach(::visit)
}
