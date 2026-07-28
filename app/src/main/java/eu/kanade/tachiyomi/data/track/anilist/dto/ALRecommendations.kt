package eu.kanade.tachiyomi.data.track.anilist.dto

import kotlinx.serialization.Serializable

@Serializable
data class ALRecommendationsResult(
    val data: Data,
) {
    @Serializable
    data class Data(val media: Media?)

    @Serializable
    data class Media(val recommendations: Recommendations)

    @Serializable
    data class Recommendations(val nodes: List<Node>)

    @Serializable
    data class Node(val mediaRecommendation: RecommendationMedia?)

    @Serializable
    data class RecommendationMedia(
        val title: Titles,
        val synonyms: List<String> = emptyList(),
    )

    @Serializable
    data class Titles(
        val romaji: String? = null,
        val english: String? = null,
        val native: String? = null,
        val userPreferred: String? = null,
    )
}
