package eu.kanade.tachiyomi.data.recommendation

import eu.kanade.tachiyomi.source.model.Filter
import eu.kanade.tachiyomi.source.model.FilterList
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RecommendationFilterRouterTest {
    @Test
    fun `routes Japanese tag into structured source filter`() {
        val school = object : Filter.CheckBox("学園") {}
        val sort = object : Filter.Sort("並び順", arrayOf("人気", "更新順")) {}
        val routed = RecommendationFilterRouter.routeTag(
            FilterList(school, sort),
            TagIdentity("校園", "school_life"),
        )
        assertTrue(school.state)
        assertEquals("", routed.query)
        assertTrue(routed.strongEvidence)
        assertEquals(1, sort.state?.index)
    }

    @Test
    fun `routes creator into nested text field without site knowledge`() {
        val author = object : Filter.Text("作者") {}
        val group = object : Filter.Group<Filter<*>>("Metadata", listOf(author)) {}
        val routed = RecommendationFilterRouter.routeCreator(
            FilterList(group),
            CreatorIdentity("山田太郎", "山田太郎"),
        )
        assertEquals("山田太郎", author.state)
        assertEquals("", routed.query)
        assertTrue(routed.strongEvidence)
    }
}
