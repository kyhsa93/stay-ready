package harness.rules

import harness.*
import java.io.File

private val BLOCK_COMMENT = Regex("""/\*[\s\S]*?\*/""")
private val LINE_COMMENT = Regex("""//[^\n]*""")

private fun stripComments(content: String): String =
    content.replace(BLOCK_COMMENT, "").replace(LINE_COMMENT, "")

private val AGGREGATE_CLASS_DECL = Regex("""\bclass\s+(\w+)\s+private\s+constructor\s*\(""")

private val VAR_PROPERTY_LINE = Regex("""^\s*var\s+(\w+)\s*[:=]""")

private fun extractBalancedBody(code: String, openParenIndex: Int): String? {
    var parentheses = 0
    var openBraceIndex = -1
    for (i in openParenIndex until code.length) {
        when (code[i]) {
            '(' -> parentheses++
            ')' -> if (--parentheses == 0) {
                openBraceIndex = (i + 1 until code.length).firstOrNull { !code[it].isWhitespace() } ?: return null
                break
            }
        }
    }
    if (code.getOrNull(openBraceIndex) != '{') return null
    var depth = 0
    for (i in openBraceIndex until code.length) {
        when (code[i]) {
            '{' -> depth++
            '}' -> {
                depth--
                if (depth == 0) return code.substring(openBraceIndex + 1, i)
            }
        }
    }
    return null
}

private fun propertyZone(body: String): String {
    val companionIdx = body.indexOf("companion object").let { if (it == -1) body.length else it }
    val funIdx = Regex("""\bfun\s+\w+\s*\(""").find(body)?.range?.first ?: body.length
    val end = minOf(companionIdx, funIdx)
    return body.substring(0, end)
}

fun checkAggregateNoPublicSetters(rootPath: String): RuleResult {
    val root = File(rootPath)
    val result = RuleResult("aggregate-no-public-setters")
    var found = false

    for (f in collectKtFiles(root)) {
        if (!f.pathContains("/domain/")) continue
        val code = stripComments(f.readText())
        val rel = f.relTo(root)

        for (m in AGGREGATE_CLASS_DECL.findAll(code)) {
            val className = m.groupValues[1]
            val body = extractBalancedBody(code, m.range.last) ?: continue
            found = true
            val zoneLines = propertyZone(body).lines()

            var classHasFailure = false
            for (i in zoneLines.indices) {
                val varMatch = VAR_PROPERTY_LINE.find(zoneLines[i]) ?: continue
                val propName = varMatch.groupValues[1]
                val nextNonBlank = zoneLines.drop(i + 1).map { it.trim() }.firstOrNull { it.isNotEmpty() }
                if (nextNonBlank != "private set") {
                    classHasFailure = true
                    result.add(
                        failFinding(
                            "$rel ($className.$propName)",
                            "an Aggregate/Entity's var property must be private set — a public setter must not be able to bypass domain methods (tactical-ddd.md)",
                        ),
                    )
                }
            }
            if (!classHasFailure) result.add(passFinding("$rel ($className)"))
        }
    }

    if (!found) result.add(skipFinding("no 'class X private constructor()' Aggregate/Entity under domain/"))
    return result
}
