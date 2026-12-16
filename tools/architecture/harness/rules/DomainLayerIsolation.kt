package harness.rules

import harness.*
import java.io.File

private val BLOCK_COMMENT = Regex("""/\*[\s\S]*?\*/""")
private val LINE_COMMENT = Regex("""//[^\n]*""")

private fun stripComments(content: String): String =
    content.replace(BLOCK_COMMENT, "").replace(LINE_COMMENT, "")

private val FORBIDDEN_LAYER_IMPORT =
    Regex("""^import\s+stayready\.\w+\.(application|infrastructure|interfaces)\b""", RegexOption.MULTILINE)

fun checkDomainLayerIsolation(rootPath: String): RuleResult {
    val root = File(rootPath)
    val result = RuleResult("domain-layer-isolation")
    var found = false

    for (f in collectKtFiles(root)) {
        if (!f.pathContains("/domain/")) continue
        found = true
        val rel = f.relTo(root)
        val code = stripComments(f.readText())
        val violation = FORBIDDEN_LAYER_IMPORT.find(code)
        if (violation != null) {
            result.add(
                failFinding(
                    rel,
                    "domain/ may not import application/·infrastructure/·interfaces/(including its own or another domain) — '${violation.value.trim()}' (layer-architecture.md)",
                ),
            )
        } else {
            result.add(passFinding("$rel (domain layer isolated)"))
        }
    }

    if (!found) result.add(skipFinding("no domain/ Kotlin files"))
    return result
}
