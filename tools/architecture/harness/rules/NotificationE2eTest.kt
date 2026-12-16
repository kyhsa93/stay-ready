package harness.rules

import harness.*
import java.io.File

fun checkNotificationE2eTest(rootPath: String): RuleResult {
    val root = File(rootPath)
    val result = RuleResult("notification-e2e-test")
    if (File(root, "src/main/kotlin/stayready").exists()) {
        val test = File(root.parentFile, "tests/e2e/test_handoff.py")
        val text = if (test.isFile) test.readText() else ""
        if ("def test_success_webhook_before_original_http_response(" in text && "guest-notice" in text) {
            result.add(passFinding(test.name))
        } else {
            result.add(failFinding(test.name, "안내 발송 경합 E2E 누락"))
        }
        return result
    }
    val found = root.walkTopDown()
        .onEnter { it.name !in setOf(".git", "build") }
        .any { it.isFile && it.name == "NotificationE2ETest.kt" && it.pathContains("/test/") }
    if (found) {
        result.add(passFinding("src/test/.../notification/NotificationE2ETest.kt"))
    } else {
        result.add(failFinding("notification/NotificationE2ETest.kt", "there is no e2e test verifying the Outbox notification-sending path"))
    }
    return result
}
