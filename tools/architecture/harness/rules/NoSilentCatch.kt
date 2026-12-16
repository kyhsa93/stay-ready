package harness.rules

import harness.*
import java.io.File

private val BLOCK_COMMENT = Regex("""/\*[\s\S]*?\*/""")
private val LINE_COMMENT = Regex("""//[^\n]*""")

private fun stripComments(content: String): String =
    content.replace(BLOCK_COMMENT, "").replace(LINE_COMMENT, "")

private val EMPTY_CATCH = Regex("""catch\s*\([^)]*\)\s*\{\s*}""")

fun checkNoSilentCatch(rootPath: String): RuleResult {
    val root = File(rootPath)
    val result = RuleResult("no-silent-catch")
    var found = false

    for (f in collectKtFiles(root)) {
        if (!(f.pathContains("/application/") || f.pathContains("/infrastructure/"))) continue
        found = true
        val rel = f.relTo(root)
        val code = stripComments(f.readText())
        if (EMPTY_CATCH.containsMatchIn(code)) {
            result.add(failFinding(rel, "empty catch blocks are forbidden — must log or rethrow (observability.md)"))
        } else {
            result.add(passFinding("$rel (no empty catch blocks)"))
        }
    }

    if (!found) result.add(skipFinding("no application/, infrastructure/ Kotlin files"))
    return result
}
