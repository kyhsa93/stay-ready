package harness.rules

import harness.*
import java.io.File

private val BLOCK_COMMENT = Regex("""/\*[\s\S]*?\*/""")
private val LINE_COMMENT = Regex("""//[^\n]*""")

private fun stripComments(content: String): String =
    content.replace(BLOCK_COMMENT, "").replace(LINE_COMMENT, "")

private val GENERIC_EXCEPTION_WITH_LITERAL =
    Regex("""\bthrow\s+(RuntimeException|IllegalStateException|IllegalArgumentException|Exception|Error)\s*\(\s*["']""")

fun checkTypedErrorsOnly(rootPath: String): RuleResult {
    val root = File(rootPath)
    val result = RuleResult("typed-errors-only")
    var found = false

    for (f in collectKtFiles(root)) {
        if (!(f.pathContains("/domain/") || f.pathContains("/application/"))) continue
        found = true
        val rel = f.relTo(root)
        val code = stripComments(f.readText())
        val violation = GENERIC_EXCEPTION_WITH_LITERAL.find(code)
        if (violation != null) {
            result.add(
                failFinding(
                    rel,
                    "a free-form string exception like '${violation.groupValues[1]}(\"...\")' is forbidden in domain/, application/ — " +
                        "only enum(code)-mapped subtypes of the sealed class exception hierarchy may be thrown (error-handling.md)",
                ),
            )
        } else {
            result.add(passFinding("$rel (uses only typed exceptions)"))
        }
    }

    if (!found) result.add(skipFinding("no domain/, application/ Kotlin files"))
    return result
}
