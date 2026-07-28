package eu.kanade.tachiyomi.data.recommendation

import java.util.ArrayDeque
import java.util.concurrent.ConcurrentHashMap

internal data class RecommendationExposure(
    val keys: Set<String>,
    val shownAtMillis: Long,
)

internal data class RecommendationExposureSnapshot(
    val entries: List<RecommendationExposure>,
) {
    fun indexOf(keys: Set<String>): Int? {
        if (keys.isEmpty()) return null
        return entries.indexOfFirst { it.keys.intersect(keys).isNotEmpty() }.takeIf { it >= 0 }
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
            val keys = identity.keys.ifEmpty { setOf(identity.primaryKey) }
            deque.removeAll { it.keys.intersect(keys).isNotEmpty() }
            deque.addFirst(RecommendationExposure(keys, now()))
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

    companion object {
        private const val MAX_ENTRIES = 40
        private const val TTL_MILLIS = 30 * 60 * 1_000L

        /**
         * Presenters are recreated for each manga screen, but exposure history belongs to the
         * source. Keeping the production store here prevents a new details page from forgetting
         * everything that was just shown on the previous page.
         */
        val shared: RecommendationExposureStore by lazy { RecommendationExposureStore() }
    }
}
