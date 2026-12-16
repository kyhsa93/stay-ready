import com.intellij.openapi.util.Disposer
import harness.collectKtFiles
import org.jetbrains.kotlin.cli.jvm.compiler.EnvironmentConfigFiles
import org.jetbrains.kotlin.cli.jvm.compiler.KotlinCoreEnvironment
import org.jetbrains.kotlin.config.CompilerConfiguration
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtClass
import org.jetbrains.kotlin.psi.KtPsiFactory
import java.io.File

private val useCase = Regex("[A-Z][a-z0-9]+[A-Z][A-Za-z0-9]*(Service|Command|Result)")
private val query = Regex("[A-Z][A-Za-z0-9]+Query")
private val handler = Regex("[A-Z][A-Za-z0-9]+Handler")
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
            !(name.endsWith("Service") && useCase.matches(name)) -> "service-name"
        area in setOf("command", "query") && (sealed || name.endsWith("Result")) &&
            !(name.endsWith("Result") && useCase.matches(name)) -> "result-name"
        area == "command" && name.endsWith("Command") && !useCase.matches(name) -> "command-name"
        else -> null
    }
}

fun verifyRoleNames(root: File, errors: MutableSet<String>) {
    val disposable = Disposer.newDisposable()
    try {
        val environment = KotlinCoreEnvironment.createForProduction(
            disposable, CompilerConfiguration(), EnvironmentConfigFiles.JVM_CONFIG_FILES
        )
        val factory = KtPsiFactory(environment.project, false)
        var count = 0
        for (file in collectKtFiles(root)) {
            val area = file.invariantSeparatorsPath.substringAfter("/application/", "").substringBefore('/')
            if (area !in setOf("command", "query", "event", "adapter")) continue
            val parsed = factory.createFile(file.name, file.readText())
            for (type in parsed.declarations.filterIsInstance<KtClass>()) {
                if (type.hasModifier(KtTokens.PRIVATE_KEYWORD)) continue
                val name = type.name ?: continue
                val location = "${file.relativeTo(root)} $name"
                count++
                if (name != file.nameWithoutExtension) errors.add("role-file: $location")
                type.violation(area, name)?.let { errors.add("$it: $location") }
            }
        }
        println("Kotlin 역할별 이름 검사 ${count}개")
    } finally {
        Disposer.dispose(disposable)
    }
}
