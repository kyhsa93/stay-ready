import com.intellij.openapi.util.Disposer
import com.intellij.psi.util.PsiTreeUtil
import harness.collectKtFiles
import org.jetbrains.kotlin.cli.jvm.compiler.EnvironmentConfigFiles
import org.jetbrains.kotlin.cli.jvm.compiler.KotlinCoreEnvironment
import org.jetbrains.kotlin.config.CompilerConfiguration
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtClass
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtDotQualifiedExpression
import org.jetbrains.kotlin.psi.KtPsiFactory
import org.jetbrains.kotlin.psi.KtTypeAlias
import org.jetbrains.kotlin.psi.KtUserType
import java.io.File

private val useCase = Regex("[A-Z][a-z0-9]+[A-Z][A-Za-z0-9]*(Command|Query|Result)")
private val query = Regex("[A-Z][A-Za-z0-9]+ReadPort")
private val handler = Regex("[A-Z][A-Za-z0-9]+EventHandler")
private val event = Regex("[A-Z][A-Za-z0-9]+Event")

private fun KtClass.violation(area: String, name: String): String? {
    val sealed = hasModifier(KtTokens.SEALED_KEYWORD)
    val concrete = !isInterface() && !isData() && !isEnum() && !isAnnotation() && !sealed
    return when {
        area == "adapter" && isInterface() && !sealed && !name.matches(Regex("[A-Z][A-Za-z0-9]+Adapter")) -> "adapter-name"
        area == "event" && concrete && !handler.matches(name) -> "handler-name"
        area == "event" && isData() && !event.matches(name) -> "event-name"
        area == "query" && isInterface() && !sealed && !query.matches(name) -> "query-name"
        area == "command" && isData() && name.endsWith("Request") -> "command-name"
        area in setOf("command", "query") && concrete &&
            !(name.endsWith(if (area == "command") "CommandHandler" else "QueryHandler") &&
                useCase.matches(name.removeSuffix("Handler"))) -> "service-name"
        area in setOf("command", "query") && (sealed || name.endsWith("Result")) &&
            !(name.endsWith("Result") && useCase.matches(name)) -> "result-name"
        area == "command" && name.endsWith("Command") && !useCase.matches(name) -> "command-name"
        else -> null
    }
}

fun cqrsViolation(source: String, target: String): String? {
    fun role(path: String): String? {
        val parts = path.split('.')
        return when (parts.getOrNull(2)) {
            "domain" -> "domain"
            "application" -> parts.getOrNull(3)
            else -> null
        }
    }
    return when (role(source) to role(target)) {
        "command" to "query" -> "command-to-query"
        "query" to "command" -> "query-to-command"
        "domain" to "query" -> "domain-to-query"
        "query" to "domain" -> "query-to-domain"
        else -> null
    }
}

fun verifyApplicationSources(root: File, errors: MutableSet<String>, commands: AggregateCommands, handlers: HandlerRules) {
    val disposable = Disposer.newDisposable()
    try {
        val environment = KotlinCoreEnvironment.createForProduction(
            disposable, CompilerConfiguration(), EnvironmentConfigFiles.JVM_CONFIG_FILES
        )
        val factory = KtPsiFactory(environment.project, false)
        var count = 0
        for (file in collectKtFiles(root)) {
            val area = file.invariantSeparatorsPath.substringAfter("/application/", "").substringBefore('/')
            val parsed = factory.createFile(file.name, file.readText())
            val source = parsed.packageFqName.asString()
            if (source.split('.').getOrNull(2) == "domain") {
                val types = PsiTreeUtil.findChildrenOfAnyType(parsed, KtClassOrObject::class.java, KtTypeAlias::class.java)
                for (type in types) {
                    val name = type.name ?: continue
                    if (name.endsWith("Query") || "query" in source.split('.').drop(3)) {
                        errors.add("domain-query: ${file.relativeTo(root)} $name")
                    }
                }
            }
            for (directive in parsed.importDirectives) {
                val target = directive.importedFqName?.asString() ?: continue
                cqrsViolation(source, target)?.let {
                    errors.add("$it-import: ${file.relativeTo(root)} ${directive.text}")
                }
            }
            val references = PsiTreeUtil.findChildrenOfAnyType(
                parsed, KtUserType::class.java, KtDotQualifiedExpression::class.java
            )
            val firstDeclaration = parsed.declarations.firstOrNull()?.textRange?.startOffset ?: continue
            for (reference in references) {
                if (reference.parent is KtUserType || reference.parent is KtDotQualifiedExpression) continue
                if (reference.textOffset < firstDeclaration) continue
                val target = reference.text.substringBefore('(').substringBefore('<').replace("`", "")
                cqrsViolation(source, target)?.let {
                    errors.add("$it-qualified: ${file.relativeTo(root)} $target")
                }
            }
            parsed.declarations.filterIsInstance<KtClass>().forEach { commands.register(it, errors) }
            parsed.declarations.filterIsInstance<KtClassOrObject>().forEach { handlers.register(it, errors) }
            if (area !in setOf("command", "query", "event", "adapter")) continue
            for (type in parsed.declarations.filterIsInstance<KtClassOrObject>()) {
                if (type.hasModifier(KtTokens.PRIVATE_KEYWORD)) continue
                val name = type.name ?: continue
                val location = "${file.relativeTo(root)} $name"
                count++
                if (name != file.nameWithoutExtension) errors.add("role-file: $location")
                (type as? KtClass)?.violation(area, name)?.let { errors.add("$it: $location") }
            }
        }
        println("Kotlin 역할별 이름 검사 ${count}개")
    } finally {
        Disposer.dispose(disposable)
    }
}
