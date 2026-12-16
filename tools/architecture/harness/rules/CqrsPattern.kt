package harness.rules

import harness.*
import java.io.File

private val WRITE_REPOSITORY_REF = Regex("""\b\w*Repository\b""")

private val BLOCK_COMMENT = Regex("""/\*[\s\S]*?\*/""")
private val LINE_COMMENT = Regex("""//[^\n]*""")

private fun stripComments(content: String): String =
    content.replace(BLOCK_COMMENT, "").replace(LINE_COMMENT, "")

fun checkCqrsPattern(rootPath: String): RuleResult {
    val root = File(rootPath)
    val result = RuleResult("cqrs-pattern")
    var found = false
    for (f in collectKtFiles(root)) {
        if (!f.pathContains("/application/query/")) continue
        found = true
        val rel = f.relTo(root)
        val code = stripComments(f.readText())
        if (WRITE_REPOSITORY_REF.containsMatchIn(code)) {
            result.add(failFinding(rel, "application/query/ must not depend on the write-model Repository(*Repository) — use only a read-only Query interface(AccountQuery etc.) (cqrs-pattern.md)"))
        } else {
            result.add(passFinding("$rel (Query does not depend on a Repository)"))
        }
    }
    if (!found) result.add(skipFinding("no application/query/ Kotlin files"))
    return result
}
