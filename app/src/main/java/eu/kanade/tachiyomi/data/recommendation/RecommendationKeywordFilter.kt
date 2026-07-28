package eu.kanade.tachiyomi.data.recommendation

import eu.kanade.tachiyomi.source.model.SManga
import java.util.Locale

internal object RecommendationKeywordFilter {
    fun parse(raw: String): List<String> = raw
        .split(',', ';', '\n', '、', '，', '；')
        .map { it.trim().lowercase(Locale.ROOT) }
        .filter(String::isNotBlank)
        .distinct()

    fun accepts(manga: SManga, keywords: List<String>): Boolean {
        if (keywords.isEmpty()) return true
        val searchable = listOfNotNull(
            manga.title,
            manga.author,
            manga.artist,
            manga.genre,
            manga.description,
        ).joinToString("\n").lowercase(Locale.ROOT)
        return keywords.none(searchable::contains)
    }
}
