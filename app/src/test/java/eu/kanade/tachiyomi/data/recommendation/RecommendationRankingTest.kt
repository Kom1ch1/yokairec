package eu.kanade.tachiyomi.data.recommendation

import eu.kanade.tachiyomi.source.model.SManga
import java.util.Random
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RecommendationRankingTest {
    @Test
    fun `one target tag is not penalized by many candidate tags`() {
        val target = manga("target", "校園")
        val pool = listOf(
            manga("a", "校園, 愛情, 喜劇, 動作, 奇幻, 懸疑"),
            manga("b", "愛情"),
            manga("c", "喜劇"),
        )
        val profile = RecommendationRanking.tagProfile(target, pool)
        val scored = RecommendationRanking.score(
            target = profile,
            candidate = pool.first(),
            routeRank = 1,
            routeWeight = 0.8,
            frequency = RecommendationRanking.documentFrequency(pool),
            documentCount = pool.size,
            verified = true,
        )
        assertNotNull(scored)
        assertTrue(scored!!.score >= 0.20)
    }

    @Test
    fun `core profile remains bounded for many tags`() {
        val target = manga("target", (1..20).joinToString { "tag$it" })
        val profile = RecommendationRanking.tagProfile(target, emptyList())
        assertEquals(4, profile.coreTags.size)
        assertEquals(16, profile.secondaryTags.size)
    }

    @Test
    fun `weighted sampling is deterministic with a fixed seed and has no duplicates`() {
        val candidates = (1..20).map {
            ScoredRecommendation(
                manga = manga("m$it", "romance, tag$it", "/m/$it"),
                tags = setOf("romance", "tag$it"),
                score = 0.3 + it / 100.0,
            )
        }
        fun sample() = RecommendationRanking.sample(
            candidates = candidates,
            limit = 10,
            exposure = RecommendationExposureSnapshot(emptyList()),
            identity = { RecommendationMetadata.identity(7, it) },
            random = Random(42),
        ).map(SManga::url)

        assertEquals(sample(), sample())
        assertEquals(10, sample().distinct().size)
    }

    @Test
    fun `sampling excludes exposed works when enough unseen candidates exist`() {
        val candidates = candidates(20)
        val exposure = RecommendationExposureSnapshot(
            candidates.take(10).mapIndexed { index, candidate ->
                RecommendationExposure(
                    RecommendationMetadata.identity(7, candidate.manga).keys,
                    index.toLong(),
                )
            },
        )

        val sampled = RecommendationRanking.sample(
            candidates = candidates,
            limit = 10,
            exposure = exposure,
            identity = { RecommendationMetadata.identity(7, it) },
            random = Random(42),
        ).map(SManga::url)

        assertEquals((11..20).map { "/m/$it" }.toSet(), sampled.toSet())
    }

    @Test
    fun `recent exposure is penalized more than old exposure`() {
        val candidates = candidates(3).map { it.copy(score = 0.5, tags = setOf("romance")) }
        val exposure = RecommendationExposureSnapshot(
            candidates.mapIndexed { index, candidate ->
                RecommendationExposure(
                    RecommendationMetadata.identity(7, candidate.manga).keys,
                    index.toLong(),
                )
            },
        )
        val selected = RecommendationRanking.sample(
            candidates = candidates,
            limit = 3,
            exposure = exposure,
            identity = { RecommendationMetadata.identity(7, it) },
            random = Random(42),
        ).map(SManga::url)

        assertEquals(listOf("/m/3", "/m/2", "/m/1"), selected)
    }

    @Test
    fun `sampling removes alias urls for the same title and creator`() {
        val original = manga("Same work", "romance", "/gallery/1").apply { author = "Creator" }
        val alias = manga("Same work", "romance", "/gallery?id=1").apply {
            author = "Creator"
            thumbnail_url = "https://cdn.example/other-cover.jpg"
        }
        val sampled = RecommendationRanking.sample(
            candidates = listOf(original, alias).map {
                ScoredRecommendation(it, setOf("romance"), 0.5)
            },
            limit = 10,
            exposure = RecommendationExposureSnapshot(emptyList()),
            identity = { RecommendationMetadata.identity(7, it) },
            random = Random(42),
        )

        assertEquals(1, sampled.size)
    }

    private fun candidates(count: Int) = (1..count).map {
        ScoredRecommendation(
            manga = manga("m$it", "romance, tag$it", "/m/$it"),
            tags = setOf("romance", "tag$it"),
            score = 0.5,
        )
    }

    private fun manga(title: String, genre: String, url: String = "/$title") = SManga.create().apply {
        this.title = title
        this.url = url
        this.genre = genre
        initialized = true
    }
}
