package stayready.shared.http.application

import java.time.Instant

data class SourcePage<T>(
    val snapshotId: String,
    val sourceVersion: Long?,
    val observedAt: Instant,
    val items: List<T>,
    val nextCursor: String?,
)

fun interface PageSource<T> {
    fun fetch(cursor: String?): SourcePage<T>?
}

sealed interface Snapshot<out T> {
    data class Complete<T>(
        val snapshotId: String,
        val sourceVersion: Long?,
        val observedAt: Instant,
        val items: List<T>,
    ) : Snapshot<T>

    data object Unknown : Snapshot<Nothing>
}

object SnapshotReader {
    fun <T> read(source: PageSource<T>): Snapshot<T> = scan(source) ?: scan(source) ?: Snapshot.Unknown

    private fun <T> scan(source: PageSource<T>): Snapshot.Complete<T>? {
        val first = source.fetch(null) ?: return null
        if (first.snapshotId.isBlank()) return null
        val seen = mutableSetOf<String>()
        val items = mutableListOf<T>()
        var page = first
        while (true) {
            if (page.snapshotId != first.snapshotId) return null
            items.addAll(page.items)
            val cursor = page.nextCursor ?: break
            if (cursor.isBlank() || !seen.add(cursor)) return null
            page = source.fetch(cursor) ?: return null
        }
        return Snapshot.Complete(first.snapshotId, first.sourceVersion, first.observedAt, items.toList())
    }
}
