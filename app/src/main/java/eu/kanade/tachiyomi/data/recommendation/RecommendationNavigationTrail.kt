package eu.kanade.tachiyomi.data.recommendation

import eu.kanade.tachiyomi.source.model.SManga
import java.util.ArrayDeque
import java.util.concurrent.ConcurrentHashMap

internal object RecommendationNavigationTrail {
    private val trails = ConcurrentHashMap<Long, ArrayDeque<Set<String>>>()

    @Synchronized
    fun record(sourceId: Long, manga: SManga) {
        val keys = RecommendationMetadata.identity(sourceId, manga).keys
        if (keys.isEmpty()) return
        val trail = trails.getOrPut(sourceId) { ArrayDeque() }
        trail.removeAll { it.intersect(keys).isNotEmpty() }
        trail.addFirst(keys)
        while (trail.size > 8) trail.removeLast()
    }

    @Synchronized
    fun keys(sourceId: Long): Set<String> = trails[sourceId].orEmpty().flatten().toSet()
}
