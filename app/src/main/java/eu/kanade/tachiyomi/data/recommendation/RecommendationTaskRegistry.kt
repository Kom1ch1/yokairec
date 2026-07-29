package eu.kanade.tachiyomi.data.recommendation

import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Job

internal object RecommendationTaskRegistry {
    private val jobs = ConcurrentHashMap<Long, MutableSet<Job>>()

    fun register(sourceId: Long, job: Job) {
        jobs.compute(sourceId) { _, current ->
            (current ?: ConcurrentHashMap.newKeySet()).apply { add(job) }
        }
        job.invokeOnCompletion { jobs[sourceId]?.remove(job) }
    }

    fun cancel(sourceId: Long) {
        jobs.remove(sourceId)?.forEach(Job::cancel)
    }
}
