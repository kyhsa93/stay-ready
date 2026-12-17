import com.tngtech.archunit.ArchConfiguration
import com.tngtech.archunit.core.domain.JavaClass
import com.tngtech.archunit.core.domain.JavaModifier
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
    ::checkAggregateIdFormat,
    ::checkAggregateNoPublicSetters,
    ::checkControllerPlacement,
    ::checkCqrsPattern,
    ::checkDockerfileConventions,
    ::checkDomainLayerIsolation,
    ::checkDomainPurity,
    ::checkErrorResponseSchema,
    ::checkEventPlacement,
    ::checkFileNaming,
    ::checkInterfaceNoInfrastructure,
    ::checkNoCrossAggregateReference,
    ::checkNoCrossBcDomainImport,
    ::checkNoCrossBcRepositoryInApplication,
    ::checkNoDirectEnvAccessOutsideConfig,
    ::checkNoEventPublisherInCommand,
    ::checkNoGenericResponseKeys,
    ::checkNoLoggingInDomain,
    ::checkNoOrmAutosyncInProdConfig,
    ::checkNoSilentCatch,
    ::checkNotificationE2eTest,
    ::checkOpenApiOperationDocumented,
    ::checkOutboxNoSyncDrain,
    ::checkPackageStructure,
    ::checkQueryHandlerNoRawAggregate,
    ::checkRateLimitWired,
    ::checkRepositoryAnnotation,
    ::checkRepositoryNaming,
    ::checkSchedulerInInfrastructureOnly,
    ::checkSealedException,
    ::checkServiceAnnotation,
    ::checkSharedInfra,
    ::checkSoftDeleteFilter,
    ::checkTransactionBoundary,
    ::checkTypedErrorsOnly,
    ::checkUtcTimestampSource,
)

private val forbidden = mapOf(
    "domain" to setOf("application", "infrastructure", "interfaces"),
    "application" to setOf("infrastructure", "interfaces"),
    "interfaces" to setOf("infrastructure"),
    "infrastructure" to setOf("interfaces"),
)

internal data class Location(val context: String, val layer: String)

internal fun JavaClass.location(): Location? {
    val parts = packageName.split('.')
    val index = parts.indexOfFirst { it in forbidden }
    if (index < 1) return null
    return Location(parts.take(index).joinToString("."), parts[index])
}

private val technicalModules = setOf("cqrs", "transaction", "persistence", "clock", "security", "http")
private val serviceModules = setOf("arrival", "integration")
private val sharedModules = technicalModules + serviceModules

private val Location.sharedModule: String?
    get() = context.takeIf { it.startsWith("stayready.shared.") }?.substringAfterLast('.')

private fun checkModule(type: JavaClass, errors: MutableSet<String>) {
    val parts = type.packageName.split('.')
    when (parts.getOrNull(1)) {
        "platform" -> errors.add("legacy-platform: ${type.name}")
        "shared" -> if (parts.getOrNull(2) !in sharedModules ||
            parts.getOrNull(3) !in setOf("application", "interfaces", "infrastructure") ||
            parts.size != 4
        ) errors.add("shared-package: ${type.name}")
        else -> if (type.location() == null || parts.getOrNull(2) !in forbidden) {
            errors.add("unclassified: ${type.name}")
        }
    }
}

private object Contexts : SliceAssignment {
    override fun getDescription() = "bounded contexts"
    override fun getIdentifierOf(javaClass: JavaClass): SliceIdentifier =
        javaClass.location()?.let { SliceIdentifier.of(it.context) } ?: SliceIdentifier.ignore()
}

fun main(args: Array<String>) {
    val sources = File(args.first()).absolutePath
    val errors = sortedSetOf<String>()
    require(sourceRules.size == 36)
    val project = File(sources)
    val commands = AggregateCommands()
    val handlers = HandlerRules()
    verifyApplicationSources(project, errors, commands, handlers)
    val kotlin = File(project, "src/main/kotlin")
    for (file in harness.collectKtFiles(kotlin)) {
        val expected = file.parentFile.relativeTo(kotlin).path.replace(File.separatorChar, '.')
        if (file.useLines { lines -> lines.firstOrNull { it.startsWith("package ") }?.trim() } != "package $expected") {
            errors.add("package-path: ${file.relativeTo(kotlin)}")
        }
    }
    val sections = mutableSetOf<String>()
    for (rule in sourceRules) {
        val result = rule(sources)
        require(sections.add(result.section))
        println("${result.section} PASS=${result.count(Kind.PASS)} FAIL=${result.count(Kind.FAIL)} SKIP=${result.count(Kind.SKIP)}")
        for (finding in result.findings.filter { it.kind == Kind.FAIL }) {
            errors.add("${result.section}: ${finding.name} ${finding.reason}")
        }
    }

    ArchConfiguration.get().setResolveMissingDependenciesFromClassPath(false)
    val classes = ClassFileImporter().importPaths(args.drop(1).map { File(it).toPath() })
    verifyReadAdapters(classes.toList(), errors)
    commands.verify(classes.toList(), errors)
    handlers.verify(classes.toList(), errors)
    val locations = classes.mapNotNull { it.location() }
    val entrypoints = setOf("stayready.StayReadyApplication", "stayready.StayReadyApplicationKt")
    for (origin in classes) {
        if (origin.name !in entrypoints) checkModule(origin, errors)
    }
    if (locations.none { it.layer == "domain" }) {
        errors.add("package-structure: <context>.domain 패키지의 컴파일된 클래스가 없습니다.")
    }
    val entities = classes.filter { it.isAnnotatedWith("jakarta.persistence.Entity") }
    val repositories = classes.filter { it.isInterface && it.location()?.layer == "domain" && it.simpleName.endsWith("Repository") }
    if (project.name == "backend") {
        if (entities.isEmpty() || repositories.isEmpty()) errors.add("jpa: 운영 엔티티 또는 도메인 저장소 누락")
        if (!classes.map { it.name }.containsAll(entrypoints)) errors.add("bootstrap: 서버 진입점 누락")
    }
    for (repository in repositories) {
        val implementations = classes.filter { !it.isInterface && repository in it.allRawInterfaces }
        val adapter = implementations.singleOrNull()
        if (adapter == null || !adapter.isAnnotatedWith("org.springframework.stereotype.Repository") ||
            adapter.packageName != repository.location()!!.context + ".infrastructure.persistence") {
            errors.add("repository-adapter: ${repository.name}")
        }
    }
    for (entity in entities) {
        if (entity.packageName.split('.').drop(2).take(2) != listOf("infrastructure", "persistence")) errors.add("entity-placement: ${entity.name}")
    }
    for (origin in classes) {
        val from = origin.location() ?: continue
        if (from.layer == "domain" && (origin.simpleName.endsWith("Query") ||
                "query" in origin.packageName.split('.').drop(3))
        ) errors.add("domain-query-class: ${origin.name}")
        if (from.layer == "domain" && origin.constructors.any { JavaModifier.PRIVATE in it.modifiers }) {
            for (method in origin.methods) {
                if (JavaModifier.PUBLIC in method.modifiers && method.name.matches(Regex("set[A-Z].*")) &&
                    method.rawParameterTypes.size == 1 && method.rawReturnType.name == "void") {
                    errors.add("domain-public-setter: ${method.fullName}")
                }
            }
        }
        if (from.sharedModule in technicalModules && origin.methods.any { it.name == "withArrivalLock" }) {
            errors.add("arrival-lock-owner: ${origin.name}")
        }
        for (dep in origin.directDependenciesFromSelf) {
            val target = dep.targetClass
            val to = target.location()
            val edge = "${origin.name} -> ${target.name}"
            if (from.layer == "domain" && listOf("org.springframework.", "jakarta.persistence.",
                    "javax.persistence.", "org.hibernate.").any { target.name.startsWith(it) }) {
                errors.add("domain-framework: $edge")
            }
            if (from.layer != "infrastructure" && listOf("java.sql.", "javax.sql.", "org.springframework.jdbc.",
                    "jakarta.persistence.", "org.hibernate.", "org.springframework.orm.").any { target.name.startsWith(it) }) {
                errors.add("persistence-boundary: $edge")
            }
            if (target !in classes) continue
            if (from.sharedModule != null && !target.name.startsWith("stayready.shared.")) {
                errors.add("shared-to-business: $edge")
            }
            if (to == null) continue
            if (from.sharedModule in technicalModules && to.sharedModule in serviceModules) {
                errors.add("shared-technical-dependency: $edge")
            }
            if (from.context != to.context && to.sharedModule != null && to.layer != "application") {
                errors.add("shared-internal: $edge")
            }
            cqrsViolation(origin.packageName, target.packageName)?.let { errors.add("$it: $edge") }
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
    val boundaryErrors = errors.count { it.substringBefore(':').contains("-to-") }
    println("CQRS 직접 참조 검사 (command ↔ query, domain ↔ query) 위반 $boundaryErrors")
    println("Harness ${sourceRules.size}개 규칙, ArchUnit ${classes.size}개 클래스, 계층 분류 ${locations.size}개")
    errors.forEach(System.err::println)
    if (errors.isNotEmpty()) exitProcess(1)
}

private fun verifyReadAdapters(classes: Collection<JavaClass>, errors: MutableSet<String>) {
    val adapters = classes.filter { type ->
        !type.isInterface && type.allRawInterfaces.any {
            ".application.query." in it.name && it.simpleName.endsWith("ReadPort")
        }
    }.mapTo(mutableSetOf()) { it.name }
    for (type in classes) {
        if (generateSequence(type.name) { name ->
                name.substringBeforeLast('$', "").takeIf { it.isNotEmpty() }
            }.none { it in adapters }
        ) continue
        val calls = type.methodCallsFromSelf.map { it.target } + type.methodReferencesFromSelf.map { it.target }
        for (target in calls) {
            if (target.owner.location()?.layer == "domain") {
                errors.add("read-port-domain-call: ${type.name} -> ${target.fullName}")
            }
        }
    }
    println("조회 포트 구현체 ${adapters.size}개 도메인 메서드 호출 검사")
}
