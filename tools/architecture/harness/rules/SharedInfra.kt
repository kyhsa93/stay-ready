package harness.rules

import harness.*
import java.io.File

fun checkSharedInfra(rootPath: String): RuleResult {
    val root = File(rootPath)
    val result = RuleResult("shared-infra")
    checkOutboxPattern(root).forEach { result.add(it) }
    checkTaskQueuePattern(root).forEach { result.add(it) }
    return result
}

private fun checkOutboxPattern(root: File): List<Finding> {
    val store = File(root, "src/main/kotlin/stayready/delivery/infrastructure/JdbcEventStore.kt")
    if (File(root, "src/main/kotlin/stayready/delivery").exists()) {
        val code = if (store.isFile) store.readText() else ""
        return listOf("publish", "relayNext", "consumeNext").map { method ->
            if (code.contains("override fun $method(")) passFinding("EventStore.$method")
            else failFinding("EventStore.$method", "outbox 구현 누락")
        }
    }
    val usesOutboxWriter = collectKtFiles(root).any { it.readText().contains("OutboxWriter") }
    if (!usesOutboxWriter) return listOf(skipFinding("no outbox pattern"))

    val outboxDirs = root.walkTopDown()
        .onEnter { it.name !in setOf("test", "build") }
        .filter { it.isDirectory && it.name == "outbox" }
        .toList()

    if (outboxDirs.isEmpty()) {
        return listOf(failFinding("outbox package", "references OutboxWriter but there is no outbox/ package"))
    }

    val hasWriter = outboxDirs.any { File(it, "OutboxWriter.kt").isFile }
    val hasPoller = outboxDirs.any { File(it, "OutboxPoller.kt").isFile }
    val hasConsumer = outboxDirs.any { File(it, "OutboxConsumer.kt").isFile }
    return if (hasWriter && hasPoller && hasConsumer) {
        listOf(passFinding("outbox package (confirmed OutboxWriter/OutboxPoller/OutboxConsumer implementations)"))
    } else {
        listOf(
            failFinding(
                "outbox package",
                "the outbox/ package exists but OutboxWriter.kt/OutboxPoller.kt/OutboxConsumer.kt could not be found",
            ),
        )
    }
}

private fun checkTaskQueuePattern(root: File): List<Finding> {
    val hasTaskFile = root.walkTopDown()
        .onEnter { it.name !in setOf("test", "build") }
        .any { it.isFile && it.extension == "kt" && it.name.contains("TaskQueue") }

    if (!hasTaskFile) return listOf(skipFinding("no task-queue pattern"))

    val hasTaskDir = root.walkTopDown()
        .onEnter { it.name !in setOf("test", "build") }
        .any { it.isDirectory && (it.name == "task-queue" || it.name == "taskqueue") }

    return if (hasTaskDir) {
        listOf(passFinding("task-queue package"))
    } else {
        listOf(failFinding("task-queue package", "a TaskQueue file exists but there is no task-queue/ package"))
    }
}
