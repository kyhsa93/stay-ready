import com.tngtech.archunit.core.domain.JavaClass
import com.tngtech.archunit.core.domain.JavaModifier
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtClass
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtObjectDeclaration

class AggregateCommands {
    private val actions = sortedSetOf<String>()
    private val aggregates = mutableSetOf<String>()
    private val commands = mutableSetOf<String>()

    fun register(type: KtClass, errors: MutableSet<String>) {
        val name = type.fqName?.asString() ?: return
        if (".application.command." in name && type.isData() && name.endsWith("Command")) commands.add(name)
        if (".domain." !in name || type.primaryConstructor?.hasModifier(KtTokens.PRIVATE_KEYWORD) != true) return

        aggregates.add(name)

        fun registerFunctions(owner: String, functions: List<KtNamedFunction>) {
            for (function in functions) {
                if (function.hasModifier(KtTokens.PRIVATE_KEYWORD) || function.hasModifier(KtTokens.INTERNAL_KEYWORD) ||
                    function.hasModifier(KtTokens.PROTECTED_KEYWORD) || function.hasModifier(KtTokens.OVERRIDE_KEYWORD)
                ) continue
                val action = "$owner.${function.name}"
                if (!actions.add(action)) errors.add("aggregate-overload: $action")
            }
        }

        registerFunctions(name, type.declarations.filterIsInstance<KtNamedFunction>())
        for (companion in type.declarations.filterIsInstance<KtObjectDeclaration>().filter { it.isCompanion() }) {
            registerFunctions("$name\$${companion.name ?: "Companion"}", companion.declarations.filterIsInstance<KtNamedFunction>())
        }
    }

    fun verify(classes: Collection<JavaClass>, errors: MutableSet<String>) {
        for (repository in classes.filter { it.isInterface && ".domain." in it.name && it.simpleName.endsWith("Repository") }) {
            val aggregate = repository.name.removeSuffix("Repository")
            if (aggregate !in aggregates || actions.none { it.startsWith("$aggregate.") || it.startsWith("$aggregate\$") }) {
                errors.add("aggregate-missing: $aggregate")
            }
        }
        verifyRepositoryFlow(classes, actions, errors)
        val owners = mutableMapOf<String, MutableSet<JavaClass>>()
        for (caller in classes) {
            for (call in caller.methodCallsFromSelf) {
                val action = "${call.target.owner.name}.${call.target.name}"
                if (action !in actions) continue
                owners.getOrPut(action) { mutableSetOf() }.add(caller)
                if (JavaModifier.PUBLIC in call.origin.modifiers && call.origin.name != "execute") {
                    errors.add("command-bypass: ${call.origin.fullName} -> $action")
                }
            }
        }
        val bindings = mutableMapOf<String, String>()
        for (action in actions) {
            val handler = owners[action]?.singleOrNull()
            val command = handler?.name?.removeSuffix("Handler")
            val context = action.substringBefore(".domain.")
            if (handler == null || !handler.name.startsWith("$context.application.command.") ||
                !handler.name.endsWith("CommandHandler") || command == null || command !in commands ||
                handler.methods.filter { it.name == "execute" && JavaModifier.PUBLIC in it.modifiers && JavaModifier.BRIDGE !in it.modifiers }.singleOrNull()
                    ?.rawParameterTypes?.singleOrNull()?.name != command
            ) {
                errors.add("aggregate-command: $action -> ${owners[action]?.map { it.name }.orEmpty()}")
                continue
            }
            val previous = bindings.put(command, action)
            if (previous != null) errors.add("shared-command: $command -> $previous, $action")
        }
        println("Aggregate 공개 동작 ${actions.size}개, 전용 명령 ${bindings.size}개")
    }
}
