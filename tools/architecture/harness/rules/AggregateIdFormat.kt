package harness.rules

import harness.*
import java.io.File

private val USES_RANDOM_UUID = Regex("""UUID\.randomUUID\(\)""")

private val STRIPS_HYPHEN = Regex("""\.replace\(\s*["']-["']|\.replace\(\s*Regex\(\s*["']-["']|\.replace\(\s*'-'""")

fun checkAggregateIdFormat(rootPath: String): RuleResult {
    val root = File(rootPath)
    val result = RuleResult("aggregate-id-format")

    val candidates = collectKtFiles(root).filter { it.name == "GenerateId.kt" || (it.pathContains("/domain/") && USES_RANDOM_UUID.containsMatchIn(it.readText())) }
    if (candidates.isEmpty()) {
        result.add(skipFinding("no GenerateId.kt"))
        return result
    }

    for (f in candidates) {
        val rel = f.relTo(root)
        val content = f.readText()

        if (!USES_RANDOM_UUID.containsMatchIn(content)) {
            result.add(skipFinding("$rel — UUID.randomUUID() not used, judged to be a different ID generation strategy and not targeted"))
            continue
        }

        if (STRIPS_HYPHEN.containsMatchIn(content)) {
            result.add(passFinding("$rel (confirmed hyphen removal)"))
        } else {
            result.add(
                failFinding(
                    rel,
                    "appears to return UUID.randomUUID().toString() as-is without removing hyphens — " +
                        "a hyphenated UUID, not a 32-digit hex string, ends up used as the Aggregate ID (aggregate-id.md)",
                ),
            )
        }
    }

    return result
}
