package harness.rules

import harness.*
import java.io.File

private val FORBIDDEN_ANNOTATIONS = Regex("@Service|@Component|@Repository|@Controller|@RestController")

private val FORBIDDEN_PERSISTENCE_IMPORT = Regex("""import\s+jakarta\.persistence""")

fun checkDomainPurity(rootPath: String): RuleResult {
    val root = File(rootPath)
    val result = RuleResult("domain-purity")
    var found = false
    for (f in collectKtFiles(root)) {
        if (!f.pathContains("/domain/")) continue
        found = true
        val rel = f.relTo(root)
        val content = f.readText()
        when {
            FORBIDDEN_ANNOTATIONS.containsMatchIn(content) ->
                result.add(failFinding(rel, "Spring annotations may not be used on a domain/ class"))
            FORBIDDEN_PERSISTENCE_IMPORT.containsMatchIn(content) ->
                result.add(failFinding(rel, "a domain/ class may not depend on JPA(jakarta.persistence) — separate it into a JpaEntity+Mapper under infrastructure/persistence"))
            else ->
                result.add(passFinding("$rel (domain purity)"))
        }
    }
    if (!found) result.add(skipFinding("no domain/ Kotlin files"))
    return result
}
