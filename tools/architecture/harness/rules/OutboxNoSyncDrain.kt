package harness.rules

import harness.*
import java.io.File

private fun stripComments(content: String): String =
    content.replace(Regex("""/\*[\s\S]*?\*/"""), "").replace(Regex("""//.*"""), "")

private val FORBIDDEN_SYMBOL = Regex("""\bOutboxRelay\b|\bOutboxPoller\b|\bOutboxConsumer\b""")
private val FORBIDDEN_CALL = Regex("""\.\s*(?:processPending|poll|drainOnce|relayNext)\s*\(""")

fun checkOutboxNoSyncDrain(rootPath: String): RuleResult {
    val root = File(rootPath)
    val result = RuleResult("outbox-no-sync-drain")
    var found = false
    for (f in collectKtFiles(root)) {
        if (!f.pathContains("/application/command/")) continue
        found = true
        val rel = f.relTo(root)
        val content = stripComments(f.readText())
        val violated = FORBIDDEN_SYMBOL.containsMatchIn(content) || FORBIDDEN_CALL.containsMatchIn(content)
        if (violated) {
            result.add(
                failFinding(
                    rel,
                    "the Command Service references OutboxRelay/OutboxPoller/OutboxConsumer or calls a drain method" +
                        "(processPending/poll/drainOnce) — publishing/consuming from the Outbox → queue is " +
                        "solely the responsibility of an independently periodic-run Poller/Consumer(no synchronous drain allowed, domain-events.md)",
                ),
            )
        } else {
            result.add(passFinding(rel))
        }
    }
    if (!found) result.add(skipFinding("no files under application/command/"))
    return result
}
