package eu.kanade.tachiyomi.data.recommendation

import eu.kanade.tachiyomi.data.preference.PreferencesHelper
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * Coordinates recommendation requests only. It never modifies or wraps the source's HTTP client,
 * so manga details, chapters, browsing, reading and covers are unaffected.
 */
internal class RecommendationRequestScheduler(
    private val preferences: PreferencesHelper,
    private val nowMillis: () -> Long = System::currentTimeMillis,
    private val monotonicNanos: () -> Long = System::nanoTime,
) {
    fun cooldownUntil(sourceId: Long): Long {
        val storedUntil = preferences.recommendationCooldownUntil(sourceId).get()
        return storedUntil.takeIf { it > nowMillis() } ?: 0L
    }

    suspend fun <T> request(
        sourceId: Long,
        intervalMillis: Long,
        block: suspend () -> T,
    ): T {
        require(intervalMillis in RecommendationSourcePolicyStore.SUPPORTED_INTERVALS)
        val cooldown = cooldownUntil(sourceId)
        if (cooldown > 0L) throw RecommendationCoolingDown(cooldown)
        if (intervalMillis == 0L) {
            return unlimitedGates.getOrPut(sourceId) { Semaphore(2) }.withPermit { block() }
        }
        val state = states.getOrPut(sourceId) { State() }
        return state.gate.withPermit {
            val now = monotonicNanos()
            val waitNanos = (state.nextStartNanos - now).coerceAtLeast(0L)
            if (waitNanos > 0L) delay((waitNanos + 999_999L) / 1_000_000L)
            val started = monotonicNanos()
            state.nextStartNanos = started + intervalMillis * 1_000_000L
            block()
        }
    }

    fun recordSuccess(sourceId: Long) {
        // A slower concurrent request can succeed after another request has already received 429.
        // That late success must not erase the active server-requested cooldown.
        if (cooldownUntil(sourceId) > 0L) return
        preferences.recommendationRateLimitCount(sourceId).set(0)
        preferences.recommendationCooldownUntil(sourceId).set(0L)
    }

    fun recordRateLimit(sourceId: Long, retryAfterMillis: Long?): Long {
        val failures = (preferences.recommendationRateLimitCount(sourceId).get() + 1).coerceAtMost(5)
        val base = BACKOFF[failures - 1]
        val jitter = Math.floorMod((sourceId xor failures.toLong()).hashCode(), 201) * base / 1_000L
        val cooldown = retryAfterMillis?.coerceAtLeast(0L) ?: (base + jitter)
        val until = nowMillis() + cooldown
        preferences.recommendationRateLimitCount(sourceId).set(failures)
        preferences.recommendationCooldownUntil(sourceId).set(until)
        return until
    }

    private class State {
        val gate = Semaphore(1)
        var nextStartNanos = 0L
    }

    private companion object {
        // Repositories belong to manga presenters, while request limits belong to a source.
        // Sharing the gates prevents two stacked manga pages from producing separate bursts.
        val states = ConcurrentHashMap<Long, State>()
        val unlimitedGates = ConcurrentHashMap<Long, Semaphore>()
        val BACKOFF = longArrayOf(15_000L, 30_000L, 60_000L, 120_000L, 300_000L)
    }
}

internal class RecommendationCoolingDown(val untilMillis: Long) : Exception()
