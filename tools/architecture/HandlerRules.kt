import com.tngtech.archunit.core.domain.JavaClass
import com.tngtech.archunit.core.domain.JavaModifier
import com.tngtech.archunit.core.domain.JavaParameterizedType
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtClass
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtProperty

const val BUS_PACKAGE = "stayready.platform.application.bus"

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
        if (listeners.isNotEmpty()) {
            errors.add("event-listener: $name")
        }
        if (role == null) {
            if (name.substringBeforeLast('.') == BUS_PACKAGE && type is KtClass && type.isInterface()) return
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
        val byName = classes.associateBy { it.name }
        val bindings = mutableMapOf<String, MutableList<String>>()
        for ((name, role) in messages) {
            val type = byName[name]
            if (type == null || type.rawInterfaces.none { it.name == "$BUS_PACKAGE.${role.suffix}" }) {
                errors.add("message-contract: $name")
            }
        }
        for (type in classes) {
            if (type.packageName.split('.').getOrNull(2) == "interfaces" &&
                type.directDependenciesFromSelf.any { it.targetClass.name.endsWith("ReadPort") }
            ) errors.add("read-port-bypass: ${type.name}")
            checkBusBoundary(type, errors)
            val implemented = type.allRawInterfaces.map { it.name }.toSet()
            for (role in Role.entries) {
                if ("$BUS_PACKAGE.${role.suffix}" in implemented && messages[type.name] != role) {
                    errors.add("message-location: ${type.name}")
                }
                if ("$BUS_PACKAGE.${role.handler}" in implemented && handlers[type.name] != role) {
                    errors.add("handler-location: ${type.name}")
                }
            }
            val role = handlers[type.name] ?: continue
            val method = type.methods.singleOrNull {
                it.name == role.method && JavaModifier.PUBLIC in it.modifiers && JavaModifier.STATIC !in it.modifiers &&
                    JavaModifier.BRIDGE !in it.modifiers
            }
            val parameter = method?.rawParameterTypes?.singleOrNull()?.name
            if (parameter != null && messages[parameter] == role) {
                bindings.getOrPut(parameter) { mutableListOf() }.add(type.name)
            }
            if (parameter == null || messages[parameter] != role ||
                (role != Role.EVENT && parameter != type.name.removeSuffix("Handler"))
            ) {
                errors.add("handler-input: ${type.name}.${role.method}($parameter)")
            }
            val contract = type.interfaces.filterIsInstance<JavaParameterizedType>()
                .singleOrNull { it.toErasure().name == "$BUS_PACKAGE.${role.handler}" }
            val arguments = contract?.actualTypeArguments.orEmpty()
            if (contract == null || arguments.firstOrNull()?.name != parameter) {
                errors.add("handler-contract: ${type.name}")
            }
            if (role != Role.EVENT && parameter != null) {
                val result = byName[parameter]?.interfaces?.filterIsInstance<JavaParameterizedType>()
                    ?.singleOrNull { it.toErasure().name == "$BUS_PACKAGE.${role.suffix}" }
                    ?.actualTypeArguments?.singleOrNull()?.name
                if (result == null || arguments.getOrNull(1)?.name != result) {
                    errors.add("handler-result: ${type.name} -> $result")
                }
            }
        }
        for ((message, role) in messages) {
            if (role == Role.EVENT) continue
            val targets = bindings[message].orEmpty()
            if (targets.isEmpty()) errors.add("unhandled-message: $message")
            if (targets.size > 1) errors.add("duplicate-handler: $message -> $targets")
        }
        for (role in Role.entries) {
            println("${role.handler} ${handlers.values.count { it == role }}개, ${role.suffix} ${messages.values.count { it == role }}개")
        }
    }
}
