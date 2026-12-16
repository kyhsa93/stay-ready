package harness.rules

import harness.*
import java.io.File

private val BLOCK_COMMENT = Regex("""/\*[\s\S]*?\*/""")
private val LINE_COMMENT = Regex("""//[^\n]*""")

private fun stripComments(content: String): String =
    content.replace(BLOCK_COMMENT, "").replace(LINE_COMMENT, "")

private val ERROR_RESPONSE_DECL = Regex("""\bdata class\s+(\w*ErrorResponse\w*)\s*\(""")
private val PROPERTY_DECL = Regex("""\bval\s+(\w+)\s*:\s*([\w<>?.]+)""")

private val REQUIRED_FIELDS =
    mapOf(
        "code" to Regex("^String$"),
        "message" to Regex("^String$"),
        "changeId" to Regex("""^String\??$"""),
    )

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

fun checkErrorResponseSchema(rootPath: String): RuleResult {
    val root = File(rootPath)
    val result = RuleResult("error-response-schema")
    var found = false

    for (f in collectKtFiles(root)) {
        val code = stripComments(f.readText())
        val rel = f.relTo(root)

        if (f.name == "ApiErrors.kt" && "mapOf(" in code) {
            found = true
            val fields = Regex(""""(\w+)"\s+to\s+""").findAll(code).map { it.groupValues[1] }.toSet()
            if (fields.containsAll(listOf("code", "message")) && REQUIRED_FIELDS.keys.containsAll(fields)) {
                result.add(passFinding(rel))
            } else {
                result.add(failFinding(rel, "StayReady Error 키 불일치"))
            }
        }
        for (m in ERROR_RESPONSE_DECL.findAll(code)) {
            val className = m.groupValues[1]
            val body = extractBalancedParens(code, m.range.last) ?: continue
            found = true

            val properties = PROPERTY_DECL.findAll(body).map { it.groupValues[1] to it.groupValues[2] }.toList()
            val propertyNames = properties.map { it.first }

            val missing = listOf("code", "message").filter { it !in propertyNames }
            val extra = propertyNames.filter { it !in REQUIRED_FIELDS.keys }

            if (missing.isNotEmpty() || extra.isNotEmpty()) {
                val reason =
                    buildString {
                        if (missing.isNotEmpty()) append("missing fields: ${missing.joinToString()}. ")
                        if (extra.isNotEmpty()) append("disallowed fields: ${extra.joinToString()}. ")
                        append("필수 code, message 및 선택 changeId")
                    }
                result.add(failFinding("$rel ($className)", reason))
                continue
            }

            val typeMismatches =
                properties.mapNotNull { (name, type) ->
                    val expected = REQUIRED_FIELDS[name] ?: return@mapNotNull null
                    if (expected.matches(type)) null else "$name: $type"
                }

            if (typeMismatches.isNotEmpty()) {
                result.add(
                    failFinding(
                        "$rel ($className)",
                        "field types don't match expectations(${typeMismatches.joinToString()}) — StayReady Error 필드는 문자열이어야 합니다",
                    ),
                )
            } else {
                result.add(passFinding("$rel ($className)"))
            }
        }
    }

    if (!found) result.add(skipFinding("no *ErrorResponse data class"))
    return result
}
