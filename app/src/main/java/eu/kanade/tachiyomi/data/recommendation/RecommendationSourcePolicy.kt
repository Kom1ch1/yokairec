package eu.kanade.tachiyomi.data.recommendation

import eu.kanade.tachiyomi.data.preference.PreferencesHelper

data class RecommendationSourcePolicy(
    val enabled: Boolean = true,
    val minRequestIntervalMillis: Long = 0L,
)

class RecommendationSourcePolicyStore(
    private val preferences: PreferencesHelper,
) {
    fun get(sourceId: Long): RecommendationSourcePolicy {
        val interval = preferences.recommendationSourceInterval(sourceId).get().toLong()
            .takeIf(SUPPORTED_INTERVALS::contains) ?: 0L
        return RecommendationSourcePolicy(
            enabled = preferences.recommendationSourceEnabled(sourceId).get(),
            minRequestIntervalMillis = interval,
        )
    }

    fun setEnabled(sourceId: Long, enabled: Boolean) {
        preferences.recommendationSourceEnabled(sourceId).set(enabled)
        RecommendationTaskRegistry.cancel(sourceId)
    }

    fun setInterval(sourceId: Long, interval: Long) {
        require(interval in SUPPORTED_INTERVALS)
        preferences.recommendationSourceInterval(sourceId).set(interval.toInt())
        RecommendationTaskRegistry.cancel(sourceId)
    }

    companion object {
        val SUPPORTED_INTERVALS = setOf(0L, 250L, 500L, 1_000L, 2_000L, 5_000L)
    }
}
