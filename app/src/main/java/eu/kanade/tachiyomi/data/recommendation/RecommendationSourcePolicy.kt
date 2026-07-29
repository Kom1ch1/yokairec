package eu.kanade.tachiyomi.data.recommendation

import eu.kanade.tachiyomi.core.preference.Preference
import eu.kanade.tachiyomi.core.preference.PreferenceStore
import eu.kanade.tachiyomi.data.preference.PreferencesHelper

data class RecommendationSourcePolicy(
    val enabled: Boolean = true,
    val minRequestIntervalMillis: Long = 0L,
) {
    init {
        require(minRequestIntervalMillis in RecommendationSourcePolicyStore.SUPPORTED_INTERVALS)
    }

    val isRateLimited: Boolean
        get() = minRequestIntervalMillis > 0L
}

class RecommendationSourcePolicyStore(
    private val preferenceStore: PreferenceStore,
) {
    constructor(preferences: PreferencesHelper) : this(preferences.preferenceStore)

    fun get(sourceId: Long): RecommendationSourcePolicy {
        val interval = intervalPreference(sourceId).get().toLong()
            .takeIf(SUPPORTED_INTERVALS::contains) ?: 0L
        return RecommendationSourcePolicy(
            enabled = enabledPreference(sourceId).get(),
            minRequestIntervalMillis = interval,
        )
    }

    fun setEnabled(sourceId: Long, enabled: Boolean) {
        RecommendationTaskRegistry.cancel(sourceId)
        enabledPreference(sourceId).set(enabled)
    }

    fun setInterval(sourceId: Long, interval: Long) {
        require(interval in SUPPORTED_INTERVALS)
        RecommendationTaskRegistry.cancel(sourceId)
        intervalPreference(sourceId).set(interval.toInt())
    }

    internal fun enabledPreference(sourceId: Long): Preference<Boolean> =
        preferenceStore.getBoolean("recommendation_source_${sourceId}_enabled_v1", true)

    internal fun intervalPreference(sourceId: Long): Preference<Int> =
        preferenceStore.getInt("recommendation_source_${sourceId}_interval_v1", 0)

    companion object {
        val SUPPORTED_INTERVALS = setOf(0L, 250L, 500L, 1_000L, 2_000L, 5_000L, 10_000L)
    }
}

internal const val UNLIMITED_INTERVAL_MILLIS = 0L

internal val SUPPORTED_RECOMMENDATION_INTERVALS: Set<Long>
    get() = RecommendationSourcePolicyStore.SUPPORTED_INTERVALS
