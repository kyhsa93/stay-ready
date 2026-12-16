import com.tngtech.archunit.ArchConfiguration
import com.tngtech.archunit.core.domain.JavaClass
import com.tngtech.archunit.core.importer.ClassFileImporter
import com.tngtech.archunit.library.dependencies.SliceAssignment
import com.tngtech.archunit.library.dependencies.SliceIdentifier
import com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices
import harness.Kind
import harness.Rule
import harness.rules.*
import java.io.File
import kotlin.system.exitProcess

private val sourceRules: List<Rule> = listOf(
    ::checkFileNaming, ::checkDomainPurity, ::checkControllerPlacement,
    ::checkRepositoryAnnotation, ::checkServiceAnnotation, ::checkAggregateNoPublicSetters,
    ::checkCqrsPattern, ::checkNoLoggingInDomain,
)

private val forbidden = mapOf(
    "domain" to setOf("application", "infrastructure", "interfaces"),
    "application" to setOf("infrastructure", "interfaces"),
    "interfaces" to setOf("infrastructure"),
    "infrastructure" to setOf("interfaces"),
)

private data class Location(val context: String, val layer: String)

private fun JavaClass.location(): Location? {
    val parts = packageName.split('.')
    val index = parts.indexOfFirst { it in forbidden }
    if (index < 1) return null
    return Location(parts.take(index).joinToString("."), parts[index])
}

private object Contexts : SliceAssignment {
    override fun getDescription() = "bounded contexts"
    override fun getIdentifierOf(javaClass: JavaClass): SliceIdentifier =
        javaClass.location()?.let { SliceIdentifier.of(it.context) } ?: SliceIdentifier.ignore()
}

fun main(args: Array<String>) {
    val sources = File(args.first()).absolutePath
    val errors = sortedSetOf<String>()
    for (rule in sourceRules) {
        val result = rule(sources)
        for (finding in result.findings.filter { it.kind == Kind.FAIL }) {
            errors.add("${result.section}: ${finding.name} ${finding.reason}")
        }
    }

    // Only import compiled production classes. External dependencies stay as stubs.
    ArchConfiguration.get().setResolveMissingDependenciesFromClassPath(false)
    val classes = ClassFileImporter().importPaths(args.drop(1).map { File(it).toPath() })
    val locations = classes.mapNotNull { it.location() }
    val bootstrapOnly = classes.map { it.name }.toSet() ==
        setOf("stayready.StayReadyApplication", "stayready.StayReadyApplicationKt")
    if (bootstrapOnly) {
        println("서버 진입점만 존재합니다. 도메인 구현은 아직 검증되지 않았습니다.")
    } else if (locations.none { it.layer == "domain" }) {
        errors.add("package-structure: <context>.domain 패키지의 컴파일된 클래스가 없습니다.")
    }
    for (origin in classes) {
        val from = origin.location() ?: continue
        for (dep in origin.directDependenciesFromSelf) {
            val target = dep.targetClass
            val to = target.location()
            val edge = "${origin.name} -> ${target.name}"
            if (from.layer == "domain" && listOf("org.springframework.", "jakarta.persistence.",
                    "javax.persistence.", "org.hibernate.").any { target.name.startsWith(it) }) {
                errors.add("domain-framework: $edge")
            }
            if (to == null || target !in classes) continue
            if (to.layer in forbidden.getValue(from.layer)) errors.add("${from.layer}-layer: $edge")
            if (from.context != to.context && to.layer in setOf("domain", "infrastructure")) {
                errors.add("cross-context: $edge")
            }
        }
    }
    if (locations.isNotEmpty()) {
        val cycles = slices().assignedFrom(Contexts).should().beFreeOfCycles().evaluate(classes)
        if (cycles.hasViolation()) errors.add("context-cycle: ${cycles.failureReport}")
    }
    println("Harness ${sourceRules.size}개 규칙, ArchUnit ${classes.size}개 클래스, 계층 분류 ${locations.size}개")
    errors.forEach(System.err::println)
    if (errors.isNotEmpty()) exitProcess(1)
}
