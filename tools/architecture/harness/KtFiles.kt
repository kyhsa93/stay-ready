package harness

import java.io.File

private val EXCLUDED_DIRS = setOf("test", ".git", "build")

fun collectKtFiles(root: File): List<File> {
    if (!root.exists()) return emptyList()
    return root.walkTopDown()
        .onEnter { dir -> dir.name !in EXCLUDED_DIRS }
        .filter { it.isFile && it.extension == "kt" }
        .sortedBy { it.path }
        .toList()
}

fun File.relTo(root: File): String =
    this.relativeTo(root).path.replace(File.separatorChar, '/')

fun File.pathContains(segment: String): Boolean =
    this.path.replace(File.separatorChar, '/').contains(segment)

fun File.segmentBefore(layer: String): String? {
    val parts = this.path.replace(File.separatorChar, '/').split('/')
    val idx = parts.indexOf(layer)
    return if (idx > 0) parts[idx - 1] else null
}
