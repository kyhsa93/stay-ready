package harness.rules

import harness.*
import java.io.File

private val BLOCK_COMMENT = Regex("""/\*[\s\S]*?\*/""")
private val LINE_COMMENT = Regex("""//[^\n]*""")

private fun stripComments(content: String): String =
    content.replace(BLOCK_COMMENT, "").replace(LINE_COMMENT, "")

private val MAPPING_ANNOTATION = Regex("""@(?:Get|Post|Put|Patch|Delete)Mapping\b""")
private val FUN_DECL = Regex("""\bfun\s+(\w+)\s*\(""")
private val OPERATION_START = Regex("""@Operation\s*\(""")
private val SUMMARY_FIELD = Regex("""\bsummary\s*=\s*"([^"]+)"""")
private val DESCRIPTION_FIELD = Regex("""\bdescription\s*=\s*"([^"]+)"""")
private val NON_2XX_RESPONSE_CODE = Regex("""responseCode\s*=\s*"[3-5]\d\d"""")

private const val DOC_REF = "docs/architecture/api-response.md — every operation needs a summary+description, and every non-2xx status it can return must be documented"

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

fun checkOpenApiOperationDocumented(rootPath: String): RuleResult {
    val root = File(rootPath)
    val result = RuleResult("openapi-operation-documented")
    var found = false

    for (f in collectKtFiles(root)) {
        if (!f.pathContains("/interfaces/")) continue
        val code = stripComments(f.readText())
        if (!MAPPING_ANNOTATION.containsMatchIn(code)) continue
        val rel = f.relTo(root)

        val firstMappingIdx = MAPPING_ANNOTATION.find(code)!!.range.first
        val classLevelBlock = code.substring(0, firstMappingIdx)
        val classLevelHasNon2xx = NON_2XX_RESPONSE_CODE.containsMatchIn(classLevelBlock)

        for (mappingMatch in MAPPING_ANNOTATION.findAll(code)) {
            found = true
            val blockStart = mappingMatch.range.first
            val funMatch = FUN_DECL.find(code, blockStart) ?: continue
            val methodName = funMatch.groupValues[1]
            val block = code.substring(blockStart, funMatch.range.first)

            val path = block.substringAfter('"', "").substringBefore('"')
            val local = path == "/__control"
            val contract = File(root.parentFile, if (local) "docs/e2e/openapi.yaml" else "contracts/stayready/openapi.yaml")
            if (local && !contract.isFile) {
                result.add(failFinding("$rel ($methodName $path)", "로컬 제어 계약 docs/e2e/openapi.yaml 누락"))
                continue
            }
            if (contract.isFile) {
                val method = mappingMatch.value.removePrefix("@").removeSuffix("Mapping").lowercase()
                val lines = contract.readLines()
                val paths = if (path == "/api/v1/webhooks/{producer}") {
                    listOf("pms", "housekeeping", "access", "messaging").map { path.replace("{producer}", it) }
                } else listOf(path)
                for (endpointPath in paths) {
                    val endpoint = lines.dropWhile { it != "  $endpointPath:" }.drop(1).takeWhile { it.startsWith("    ") }
                    val operation = endpoint.dropWhile { it != "    $method:" }.drop(1).takeWhile { it.startsWith("      ") }
                    if (listOf("summary", "description").all { key -> operation.any { it.startsWith("      $key: ") && it.substringAfter(':').isNotBlank() } } &&
                        operation.any { it.matches(Regex("""        ['"]?[345]\d\d['"]?:.*""")) }) {
                        result.add(passFinding("$method $endpointPath"))
                    } else {
                        result.add(failFinding("$rel ($methodName $endpointPath)", "OpenAPI 계약의 경로·메서드·설명·오류 응답 확인 필요"))
                    }
                }
                continue
            }
            val operationMatch = OPERATION_START.find(block)
            if (operationMatch == null) {
                result.add(failFinding("$rel ($methodName)", "no @Operation annotation — $DOC_REF"))
                continue
            }
            val operationBody = extractBalancedParens(block, operationMatch.range.last) ?: ""
            val hasSummary = SUMMARY_FIELD.find(operationBody)?.groupValues?.get(1)?.isNotBlank() == true
            val hasDescription = DESCRIPTION_FIELD.find(operationBody)?.groupValues?.get(1)?.isNotBlank() == true

            val missingParts = mutableListOf<String>()
            if (!hasSummary) missingParts += "summary"
            if (!hasDescription) missingParts += "description"

            val hasNon2xx = classLevelHasNon2xx || NON_2XX_RESPONSE_CODE.containsMatchIn(block)
            if (!hasNon2xx) missingParts += "a non-2xx @ApiResponse"

            if (missingParts.isNotEmpty()) {
                result.add(failFinding("$rel ($methodName)", "missing ${missingParts.joinToString(", ")} — $DOC_REF"))
            } else {
                result.add(passFinding("$rel ($methodName)"))
            }
        }
    }

    if (!found) result.add(skipFinding("no @GetMapping/@PostMapping/@PutMapping/@PatchMapping/@DeleteMapping in interfaces/"))
    return result
}
