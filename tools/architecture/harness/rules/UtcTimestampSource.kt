package harness.rules

import harness.*
import java.io.File

private val BLOCK_COMMENT = Regex("""/\*[\s\S]*?\*/""")
private val LINE_COMMENT = Regex("""//[^\n]*""")

private val BARE_NOW = Regex("""\b(LocalDateTime|LocalDate)\.now\(\s*\)""")

private fun stripComments(content: String): String =
    content.replace(BLOCK_COMMENT, "").replace(LINE_COMMENT, "")

fun checkUtcTimestampSource(rootPath: String): RuleResult {
    val root = File(rootPath)
    val result = RuleResult("utc-timestamp-source")
    var found = false

    for (f in collectKtFiles(root)) {
        if (!(f.pathContains("/domain/") || f.pathContains("/infrastructure/persistence/"))) continue
        found = true
        val rel = f.relTo(root)
        val code = stripComments(f.readText())
        val bare = BARE_NOW.findAll(code).count()
        if (bare > 0) {
            result.add(
                failFinding(
                    rel,
                    "reads the clock with a bare LocalDateTime.now()/LocalDate.now() ($bare call(s)) — the no-argument " +
                        "form resolves against the JVM's default zone, so the wall clock written into a TIMESTAMP " +
                        "(without time zone) column depends on the machine the process runs on. Route every persisted / " +
                        "domain-event / period-arithmetic timestamp through the project's shared UTC clock helper " +
                        "(common's nowUtc()/todayUtc(), i.e. LocalDateTime.now(ZoneOffset.UTC)). Elapsed-time " +
                        "measurement may keep reading the default clock and lives outside this rule's scope, " +
                        "domain/ and infrastructure/persistence/ (conventions.md)",
                ),
            )
        } else {
            result.add(passFinding("$rel (UTC clock source)"))
        }
    }

    if (!found) result.add(skipFinding("no Kotlin files under domain/, infrastructure/persistence/"))
    return result
}
