package eu.kanade.tachiyomi.data.recommendation

import java.util.ArrayDeque
import java.util.concurrent.ConcurrentHashMap

internal data class RecommendationExposure(
    val key: String,
    val shownAtMillis: Long,
)

internal data class RecommendationExposureSnapshot(
    val entries: List<RecommendationExposure>,
) {
    fun indexOf(keys: Set<String>): Int? {
        if (keys.isEmpty()) return null
        return entries.indexOfFirst { it.key in keys }.takeIf { it >= 0 }
    }
}

internal class RecommendationExposureStore(
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val sourceEntries = ConcurrentHashMap<Long, ArrayDeque<RecommendationExposure>>()

    @Synchronized
    fun snapshot(sourceId: Long): RecommendationExposureSnapshot {
        prune(sourceId)
        return RecommendationExposureSnapshot(sourceEntries[sourceId]?.toList().orEmpty())
    }

    @Synchronized
    fun record(sourceId: Long, identities: List<RecommendationIdentity>) {
        val deque = sourceEntries.getOrPut(sourceId) { ArrayDeque() }
        identities.asReversed().forEach { identity ->
            identity.keys.forEach { key ->
                deque.removeAll { it.key == key }
                deque.addFirst(RecommendationExposure(key, now()))
            }
        }
        while (deque.size > MAX_ENTRIES) deque.removeLast()
        prune(sourceId)
    }

    private fun prune(sourceId: Long) {
        val deque = sourceEntries[sourceId] ?: return
        val cutoff = now() - TTL_MILLIS
        deque.removeAll { it.shownAtMillis < cutoff }
        if (deque.isEmpty()) sourceEntries.remove(sourceId)
    }

    private companion object {
        const val MAX_ENTRIES = 40
        const val TTL_MILLIS = 30 * 60 * 1_000L
    }
}
