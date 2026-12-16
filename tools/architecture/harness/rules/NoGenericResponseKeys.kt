package harness.rules

import harness.*
import java.io.File

private val BLOCK_COMMENT = Regex("""/\*[\s\S]*?\*/""")
private val LINE_COMMENT = Regex("""//[^\n]*""")

private fun stripComments(content: String): String =
    content.replace(BLOCK_COMMENT, "").replace(LINE_COMMENT, "")

private fun inResponseScope(f: File): Boolean =
    f.pathContains("/interfaces/") || f.pathContains("/application/query/") || f.pathContains("/application/command/")

private val DATA_CLASS_DECL = Regex("""\bdata class\s+(\w+)\s*\(""")

private fun extractBalancedParens(code: String, openParenIndex: Int): String? {
    if (code.getOrNull(openParenIndex) != '(') return null
    var depth = 0
    for (i in openParenIndex until code.length) {
        when (code[i]) {
            '(' -> depth++
            ')' -> {
                depth--
                if (depth == 0) return code.substring(openParenIndex + 1, i)
            }
        }
    }
    return null
}

private val FORBIDDEN_LIST_PROPERTY = Regex("""\bval\s+(result|data|items)\s*:\s*List<""")

private const val DOC_REF = "root api-response.md — a list-response key name must be the domain object's plural form; generic keys like result/data/items are forbidden"

fun checkNoGenericResponseKeys(rootPath: String): RuleResult {
    val root = File(rootPath)
    val result = RuleResult("no-generic-response-keys")
    var found = false

    for (f in collectKtFiles(root)) {
        if (!inResponseScope(f)) continue
        val code = stripComments(f.readText())
        val rel = f.relTo(root)

        for (m in DATA_CLASS_DECL.findAll(code)) {
            val className = m.groupValues[1]
            val body = extractBalancedParens(code, m.range.last) ?: continue
            found = true

            val violations = FORBIDDEN_LIST_PROPERTY.findAll(body).map { it.groupValues[1] }.toList()
            if (violations.isNotEmpty()) {
                result.add(
                    failFinding(
                        "$rel ($className)",
                        "using a generic key(${violations.joinToString()}) for a List<...> property is forbidden — it must be named after the domain object's plural form ($DOC_REF)",
                    ),
                )
            } else {
                result.add(passFinding("$rel ($className)"))
            }
        }
    }

    if (!found) result.add(skipFinding("no data class inside interfaces/, application/query/, application/command/"))
    return result
}
