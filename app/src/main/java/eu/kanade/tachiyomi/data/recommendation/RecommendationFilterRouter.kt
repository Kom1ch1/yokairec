package eu.kanade.tachiyomi.data.recommendation

import eu.kanade.tachiyomi.source.model.Filter
import eu.kanade.tachiyomi.source.model.FilterList

internal data class RoutedFilters(
    val filters: FilterList,
    val query: String,
    val strongEvidence: Boolean,
)

internal object RecommendationFilterRouter {
    private val exclusionWords = listOf(
        "exclude", "excluding", "without", "排除", "不含", "剔除", "除外", "含めない", "제외",
    )
    private val tagFields = setOf(
        "tag", "tags", "label", "labels", "标签", "标签名", "標籤", "タグ", "タグ名", "태그",
    )
    private val genreFields = setOf(
        "genre", "genres", "type", "theme", "题材", "題材", "类型", "類型", "ジャンル", "장르",
    )
    private val categoryFields = setOf(
        "category", "categories", "分类", "分類", "カテゴリ", "カテゴリー", "카테고리",
    )
    private val freshnessWords = listOf(
        "latest", "newest", "recent", "updated", "update date", "date added",
        "最新", "最近", "更新", "新着", "更新順", "최신", "업데이트",
    )

    fun routeTag(filters: FilterList, tag: TagIdentity): RoutedFilters {
        fun excluded(name: String): Boolean {
            val normalized = RecommendationMetadata.normalize(name)
            return exclusionWords.any { normalized.contains(RecommendationMetadata.normalize(it)) }
        }

        fun matches(value: String): Boolean {
            val normalized = RecommendationMetadata.normalize(value)
            return normalized == tag.normalizedName ||
                RecommendationMetadata.extractTags(tagManga(value))
                    .any { it.normalizedName == tag.normalizedName }
        }

        fun applyStructured(filter: Filter<*>): Boolean {
            if (excluded(filter.name)) return false
            when (filter) {
                is Filter.CheckBox -> if (matches(filter.name)) {
                    filter.state = true
                    return true
                }
                is Filter.TriState -> if (matches(filter.name)) {
                    filter.state = Filter.TriState.STATE_INCLUDE
                    return true
                }
                is Filter.Select<*> -> {
                    val index = filter.values.indexOfFirst { matches(it.toString()) }
                    if (index >= 0) {
                        filter.state = index
                        return true
                    }
                }
                is Filter.Group<*> -> filter.state.forEach { child ->
                    if (child is Filter<*> && applyStructured(child)) return true
                }
                else -> Unit
            }
            return false
        }

        val structured = filters.any(::applyStructured)
        if (structured) {
            preferFresh(filters)
            return RoutedFilters(filters, "", strongEvidence = true)
        }

        data class TextRoute(val filter: Filter.Text, val priority: Int)
        val textRoutes = mutableListOf<TextRoute>()
        fun fieldPriority(name: String): Int? {
            val normalized = RecommendationMetadata.normalize(name)
            return when (normalized) {
                in tagFields -> 0
                in genreFields -> 1
                in categoryFields -> 2
                else -> null
            }
        }
        fun collectText(filter: Filter<*>, inherited: Int? = null) {
            if (excluded(filter.name)) return
            when (filter) {
                is Filter.Text -> {
                    val priority = listOfNotNull(fieldPriority(filter.name), inherited).minOrNull()
                    if (priority != null) textRoutes += TextRoute(filter, priority)
                }
                is Filter.Group<*> -> {
                    val priority = fieldPriority(filter.name) ?: inherited
                    filter.state.forEach { child ->
                        if (child is Filter<*>) collectText(child, priority)
                    }
                }
                else -> Unit
            }
        }
        filters.forEach { collectText(it) }
        val text = textRoutes.minByOrNull(TextRoute::priority)
        if (text != null) {
            text.filter.state = tag.displayName
            preferFresh(filters)
            return RoutedFilters(filters, "", strongEvidence = text.priority == 0)
        }
        return RoutedFilters(filters, tag.displayName, strongEvidence = false)
    }

    fun routeCreator(filters: FilterList, creator: CreatorIdentity): RoutedFilters {
        val creatorFields = setOf(
            "author", "authors", "writer", "writers", "artist", "artists", "illustrator",
            "作者", "著者", "作家", "画师", "畫師", "漫画家", "漫画家", "作画",
            "circle", "group", "社团", "社團", "サークル", "グループ", "작가", "그림",
        )
        fun find(filter: Filter<*>): Filter.Text? {
            when (filter) {
                is Filter.Text -> if (RecommendationMetadata.normalize(filter.name) in creatorFields) return filter
                is Filter.Group<*> -> filter.state.forEach { child ->
                    if (child is Filter<*>) find(child)?.let { return it }
                }
                else -> Unit
            }
            return null
        }
        filters.firstNotNullOfOrNull(::find)?.let {
            it.state = creator.displayName
            preferFresh(filters)
            return RoutedFilters(filters, "", strongEvidence = true)
        }
        return RoutedFilters(filters, creator.displayName, strongEvidence = false)
    }

    private fun preferFresh(filters: FilterList) {
        fun apply(filter: Filter<*>): Boolean {
            when (filter) {
                is Filter.Sort -> {
                    val index = filter.values.indexOfFirst { value ->
                        val normalized = RecommendationMetadata.normalize(value)
                        freshnessWords.any { normalized.contains(RecommendationMetadata.normalize(it)) }
                    }
                    if (index >= 0) {
                        filter.state = Filter.Sort.Selection(index, ascending = false)
                        return true
                    }
                }
                is Filter.Group<*> -> filter.state.forEach { child ->
                    if (child is Filter<*> && apply(child)) return true
                }
                else -> Unit
            }
            return false
        }
        filters.any(::apply)
    }

    private fun tagManga(value: String) = eu.kanade.tachiyomi.source.model.SManga.create().apply {
        title = value
        url = ""
        genre = value
    }
}
