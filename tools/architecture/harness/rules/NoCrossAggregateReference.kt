package harness.rules

import harness.*
import java.io.File

private val BLOCK_COMMENT = Regex("""/\*[\s\S]*?\*/""")
private val LINE_COMMENT = Regex("""//[^\n]*""")

private fun stripComments(content: String): String =
    content.replace(BLOCK_COMMENT, "").replace(LINE_COMMENT, "")

private fun propertyLineRegexFor(typeName: String) =
    Regex("""\b(var|val)\s+\w+\s*:\s*(List<)?$typeName\??>?\b""", RegexOption.MULTILINE)

fun checkNoCrossAggregateReference(rootPath: String): RuleResult {
    val root = File(rootPath)
    val result = RuleResult("no-cross-aggregate-reference")
    val declaration = Regex("""\bclass\s+(\w+)\s+private\s+constructor\s*\(""")
    val aggregates = collectKtFiles(root).filter { it.pathContains("/domain/") }.flatMap { file ->
        declaration.findAll(stripComments(file.readText())).map { file to it.groupValues[1] }
    }
    for ((file, name) in aggregates) {
        for ((_, other) in aggregates) {
            if (name != other) checkNoFieldReference(file, root, other, result)
        }
    }
    if (result.findings.isEmpty()) result.add(skipFinding("비교할 Aggregate 쌍 없음"))
    return result
}

private fun checkNoFieldReference(file: File, root: File, forbiddenType: String, result: RuleResult) {
    val code = stripComments(file.readText())
    val rel = file.relTo(root)
    if (propertyLineRegexFor(forbiddenType).containsMatchIn(code)) {
        result.add(
            failFinding(
                rel,
                "must not directly reference another Aggregate($forbiddenType) as a field — only ID references like ${forbiddenType.replaceFirstChar { it.lowercase() }}Id: String are allowed (domain-service.md)",
            ),
        )
    } else {
        result.add(passFinding("$rel (does not reference the $forbiddenType field)"))
    }
}
