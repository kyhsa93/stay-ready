package harness.rules

import harness.*
import java.io.File

private val SCHEDULER_SIGNAL = Regex("""@Scheduled\b|@EnableScheduling\b""")

fun checkSchedulerInInfrastructureOnly(rootPath: String): RuleResult {
    val root = File(rootPath)
    val result = RuleResult("scheduler-in-infrastructure-only")
    var found = false

    for (f in collectKtFiles(root)) {
        val content = f.readText()
        if (!SCHEDULER_SIGNAL.containsMatchIn(content)) continue
        found = true
        val rel = f.relTo(root)
        if (f.pathContains("/domain/") || f.pathContains("/application/")) {
            result.add(failFinding(rel, "@Scheduled/@EnableScheduling may not be used in domain/, application/ — place it only in infrastructure/(or shared infrastructure) (scheduling.md)"))
        } else {
            result.add(passFinding("$rel (Scheduler is located outside domain/application)"))
        }
    }

    if (!found) result.add(skipFinding("no @Scheduled/@EnableScheduling usage"))
    return result
}
