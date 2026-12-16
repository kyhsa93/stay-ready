package harness.rules

import harness.*
import java.io.File

private val LOGGING_SIGNAL = Regex(
    """import\s+org\.slf4j|import\s+mu\.KotlinLogging|import\s+io\.github\.oshai\.kotlinlogging|LoggerFactory\.getLogger|KotlinLogging\.logger""",
)

fun checkNoLoggingInDomain(rootPath: String): RuleResult {
    val root = File(rootPath)
    val result = RuleResult("no-logging-in-domain")
    var found = false

    for (f in collectKtFiles(root)) {
        if (!f.pathContains("/domain/")) continue
        found = true
        val rel = f.relTo(root)
        val content = f.readText()
        if (LOGGING_SIGNAL.containsMatchIn(content)) {
            result.add(failFinding(rel, "logging is forbidden in the domain/ layer — SLF4J/kotlin-logging etc. may not be used (observability.md)"))
        } else {
            result.add(passFinding("$rel (no logging used)"))
        }
    }

    if (!found) result.add(skipFinding("no domain/ Kotlin files"))
    return result
}
