import com.tngtech.archunit.core.domain.JavaClass
import com.tngtech.archunit.core.domain.JavaModifier
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtClass
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtProperty

private enum class Role(val suffix: String, val method: String) {
    COMMAND("Command", "execute"),
    QUERY("Query", "execute"),
    EVENT("Event", "handle");

    val path = ".application.${name.lowercase()}."
    val handler = suffix + "Handler"
}

class HandlerRules {
    private val messages = mutableMapOf<String, Role>()
    private val handlers = mutableMapOf<String, Role>()

    fun register(type: KtClassOrObject, errors: MutableSet<String>) {
        val name = type.fqName?.asString() ?: return
        val functions = type.declarations.filterIsInstance<KtNamedFunction>()
        val listeners = functions.filter { fn -> fn.annotationEntries.any { it.shortName?.asString() == "EventListener" } }
        val role = Role.entries.firstOrNull { it.path in name }
        if (listeners.isNotEmpty() && (role != Role.EVENT || !name.endsWith(Role.EVENT.handler) ||
                listeners.singleOrNull()?.name != Role.EVENT.method)
        ) {
            errors.add("event-listener: $name")
        }
        if (role == null) {
            if (Role.entries.any { name.endsWith(it.handler) }) errors.add("handler-location: $name")
            return
        }
        if (type is KtClass && type.isInterface()) return
        if (type.hasModifier(KtTokens.DATA_KEYWORD)) {
            if (name.endsWith(role.suffix)) {
                messages[name] = role
                if (type.primaryConstructorParameters.any { it.isMutable } ||
                    type.declarations.filterIsInstance<KtProperty>().any { it.isVar }
                ) errors.add("mutable-message: $name")
            }
            return
        }
        if (!name.endsWith(role.handler)) return
        handlers[name] = role
        val publicFunctions = functions.filterNot {
            it.hasModifier(KtTokens.PRIVATE_KEYWORD) || it.hasModifier(KtTokens.PROTECTED_KEYWORD) ||
                it.hasModifier(KtTokens.INTERNAL_KEYWORD)
        }
        val entry = publicFunctions.singleOrNull()
        val input = entry?.valueParameters?.singleOrNull()
        if (entry?.name != role.method || input == null || input.isVarArg || input.hasDefaultValue() ||
            input.typeReference?.text?.endsWith("?") == true || entry.receiverTypeReference != null
        ) errors.add("handler-entry: $name.${role.method}(${role.suffix})")
    }

    fun verify(classes: Collection<JavaClass>, errors: MutableSet<String>) {
        val consumed = mutableSetOf<String>()
        for (type in classes) {
            if (type.packageName.split('.').getOrNull(2) == "interfaces" &&
                type.directDependenciesFromSelf.any { it.targetClass.name.endsWith("ReadPort") }
            ) errors.add("read-port-bypass: ${type.name}")
            val role = handlers[type.name] ?: continue
            val method = type.methods.singleOrNull {
                it.name == role.method && JavaModifier.PUBLIC in it.modifiers && JavaModifier.STATIC !in it.modifiers
            }
            val parameter = method?.rawParameterTypes?.singleOrNull()?.name
            if (parameter == null || messages[parameter] != role ||
                (role != Role.EVENT && parameter != type.name.removeSuffix("Handler"))
            ) {
                errors.add("handler-input: ${type.name}.${role.method}($parameter)")
            } else {
                consumed.add(parameter)
            }
        }
        for (message in messages.keys - consumed) errors.add("unhandled-message: $message")
        for (role in Role.entries) {
            println("${role.handler} ${handlers.values.count { it == role }}개, ${role.suffix} ${messages.values.count { it == role }}개")
        }
    }
}
