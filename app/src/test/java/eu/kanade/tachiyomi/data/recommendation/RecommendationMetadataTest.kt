package eu.kanade.tachiyomi.data.recommendation

import eu.kanade.tachiyomi.source.model.SManga
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RecommendationMetadataTest {
    @Test
    fun `normalizes simplified traditional Japanese Korean and mixed tags`() {
        val manga = manga(
            genre = "愛情 歡樂向 校園, 恋愛・学園, 로맨스, romance new",
        )
        val tags = RecommendationMetadata.extractTags(manga).map(TagIdentity::normalizedName).toSet()
        assertTrue("romance" in tags)
        assertTrue("comedy" in tags)
        assertTrue("school_life" in tags)
    }

    @Test
    fun `extracts creators conservatively and does not inspect description`() {
        val manga = manga(
            author = "山田太郎、Circle: Example",
            artist = "홍길동; Jane Doe",
            description = "Circle: Must Not Become A Creator",
        )
        val creators = RecommendationMetadata.extractCreators(manga).map(CreatorIdentity::normalizedName)
        assertEquals(setOf("山田太郎", "example", "홍길동", "jane doe"), creators.toSet())
        assertFalse(creators.any { it.contains("must not") })
    }

    @Test
    fun `identity preserves work query and removes tracking query`() {
        val left = manga(
            title = "Title",
            author = "Author",
            url = "https://example.org/view?utm_source=x&id=42&gid=7",
        )
        val alias = manga(
            title = "Title",
            author = "Author",
            url = "https://example.org/view?gid=7&id=42&fbclid=x",
        )
        val other = manga(
            title = "Title",
            author = "Other Author",
            url = "https://example.org/view?id=43&gid=7",
        )
        val leftIdentity = RecommendationMetadata.identity(1, left)
        assertTrue(RecommendationMetadata.sameWork(leftIdentity, RecommendationMetadata.identity(1, alias)))
        assertFalse(RecommendationMetadata.sameWork(leftIdentity, RecommendationMetadata.identity(1, other)))
        assertNotEquals(leftIdentity, RecommendationMetadata.identity(2, left))
    }

    private fun manga(
        title: String = "Target",
        url: String = "/manga/1",
        author: String? = null,
        artist: String? = null,
        genre: String? = null,
        description: String? = null,
    ) = SManga.create().apply {
        this.title = title
        this.url = url
        this.author = author
        this.artist = artist
        this.genre = genre
        this.description = description
        initialized = true
    }
}
