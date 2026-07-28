package eu.kanade.tachiyomi.data.recommendation

import eu.kanade.tachiyomi.source.model.SManga

data class RecommendationRows(
    val creatorWorks: List<SManga> = emptyList(),
    val similarManga: List<SManga> = emptyList(),
    val isFinal: Boolean = false,
)

internal data class CreatorIdentity(
    val displayName: String,
    val normalizedName: String,
)

internal data class TagIdentity(
    val displayName: String,
    val normalizedName: String,
)

internal data class TagProfile(
    val allTags: Set<String>,
    val coreTags: Set<String>,
    val secondaryTags: Set<String>,
    val routeTags: List<TagIdentity>,
)

internal data class RecommendationIdentity(
    val sourceId: Long,
    val canonicalUrl: String,
    val exactTitle: String,
    val baseTitle: String,
    val creators: Set<String>,
    val cover: String?,
    val series: Set<String>,
) {
    val keys: Set<String>
        get() = buildSet {
            if (canonicalUrl.isNotBlank()) add("$sourceId:url:$canonicalUrl")
            creators.forEach { creator ->
                if (exactTitle.isNotBlank()) add("$sourceId:title:$exactTitle:$creator")
                series.forEach { series -> add("$sourceId:series:$baseTitle:$creator:$series") }
                cover?.let { cover -> add("$sourceId:cover:$baseTitle:$creator:$cover") }
            }
        }

    val primaryKey: String
        get() = keys.minOrNull() ?: "$sourceId:unknown:$exactTitle"
}

internal data class RecommendationCandidate(
    val manga: SManga,
    val routeRank: Int,
    val routeWeight: Double,
    val verified: Boolean,
    val authoritative: Boolean = false,
)

internal data class ScoredRecommendation(
    val manga: SManga,
    val tags: Set<String>,
    val score: Double,
)
