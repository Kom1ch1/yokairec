package eu.kanade.tachiyomi.data.recommendation

import eu.kanade.tachiyomi.source.model.SManga
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Test

class RecommendationExposureStoreTest {
    @Test
    fun `capacity counts works rather than identity aliases`() {
        val store = RecommendationExposureStore { 1_000L }
        val identities = (1..40).map { index ->
            RecommendationMetadata.identity(
                7,
                manga("Work $index", "/gallery/$index", "Creator $index"),
            )
        }

        store.record(7, identities)

        val snapshot = store.snapshot(7)
        assertEquals(40, snapshot.entries.size)
        identities.forEach { assertNotNull(snapshot.indexOf(it.keys)) }
    }

    @Test
    fun `recording an alias refreshes one existing work`() {
        var now = 1_000L
        val store = RecommendationExposureStore { now }
        val original = RecommendationMetadata.identity(
            7,
            manga("Same work", "/gallery/1", "Creator"),
        )
        val alias = RecommendationMetadata.identity(
            7,
            manga("Same work", "/gallery?id=1", "Creator"),
        )

        store.record(7, listOf(original))
        now++
        store.record(7, listOf(alias))

        val snapshot = store.snapshot(7)
        assertEquals(1, snapshot.entries.size)
        assertNotNull(snapshot.indexOf(original.keys))
        assertNotNull(snapshot.indexOf(alias.keys))
    }

    private fun manga(title: String, url: String, author: String) = SManga.create().apply {
        this.title = title
        this.url = url
        this.author = author
        initialized = true
    }
}
