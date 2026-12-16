package harness.rules

import harness.*
import java.io.File

private val BLOCK_COMMENT = Regex("""/\*[\s\S]*?\*/""")
private val LINE_COMMENT = Regex("""//[^\n]*""")

private fun stripComments(content: String): String =
    content.replace(BLOCK_COMMENT, "").replace(LINE_COMMENT, "")

private val DOMAIN_IMPORT =
    Regex("""^import\s+stayready\.(\w+)\.domain\.(\w+)\b""", RegexOption.MULTILINE)

fun checkNoCrossBcDomainImport(rootPath: String): RuleResult {
    val root = File(rootPath)
    val result = RuleResult("no-cross-bc-domain-import")
    var found = false

    for (f in collectKtFiles(root)) {
        if (!f.pathContains("/domain/")) continue
        val ownBc = f.segmentBefore("domain") ?: continue
        found = true
        val rel = f.relTo(root)
        val code = stripComments(f.readText())

        var fileHasFailure = false
        for (m in DOMAIN_IMPORT.findAll(code)) {
            val importedBc = m.groupValues[1]
            val importedType = m.groupValues[2]
            if (importedBc != ownBc) {
                fileHasFailure = true
                result.add(
                    failFinding(
                        rel,
                        "may not directly import domain/$importedType from another BC($importedBc) — other Aggregates may only be referenced by ID(<noun>Id: String); if multiple Aggregates are needed, a Domain Service must receive them as function parameters (tactical-ddd.md)",
                    ),
                )
            }
        }
        if (!fileHasFailure) result.add(passFinding("$rel (no cross-BC domain reference)"))
    }

    if (!found) result.add(skipFinding("no domain/ Kotlin files"))
    return result
}
