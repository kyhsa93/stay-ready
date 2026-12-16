package harness.rules

import harness.*
import java.io.File

private val DDL_AUTO_LINE = Regex("""(?:ddl-auto|hbm2ddl\.auto|schema-generation\.database\.action)["']?\s*(?:[:=]|to\b)\s*['"]?([^'",\s]+)""")

fun checkNoOrmAutosyncInProdConfig(rootPath: String): RuleResult {
    val root = File(rootPath)
    val result = RuleResult("no-orm-autosync-in-prod-config")
    val files = File(root, "src/main/resources").walkTopDown()
        .filter { it.isFile && it.name.startsWith("application") && it.extension in setOf("yml", "yaml", "properties") }
        .toList() + collectKtFiles(root)
    for (file in files) {
        for (match in DDL_AUTO_LINE.findAll(file.readText())) {
            val value = match.groupValues[1]
            result.add(
                if (value in setOf("validate", "none")) passFinding(file.relTo(root))
                else failFinding(file.relTo(root), "스키마 자동 변경 금지 ($value)")
            )
        }
    }
    if (result.findings.isEmpty()) result.add(skipFinding("스키마 자동 변경 설정 없음"))
    return result
}
