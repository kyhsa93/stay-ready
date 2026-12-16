package harness

enum class Kind { PASS, FAIL, SKIP }

data class Finding(val kind: Kind, val name: String, val reason: String = "")

class RuleResult(val section: String) {
    val findings: MutableList<Finding> = mutableListOf()

    fun add(finding: Finding) {
        findings.add(finding)
    }

    fun count(kind: Kind): Int = findings.count { it.kind == kind }
}

fun passFinding(name: String): Finding = Finding(Kind.PASS, name)
fun failFinding(name: String, reason: String): Finding = Finding(Kind.FAIL, name, reason)
fun skipFinding(message: String): Finding = Finding(Kind.SKIP, message)

typealias Rule = (String) -> RuleResult
