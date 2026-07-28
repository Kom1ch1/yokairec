package eu.kanade.tachiyomi.data.recommendation

import eu.kanade.tachiyomi.source.model.SManga
import java.security.SecureRandom
import kotlin.math.exp
import kotlin.math.ln

internal object RecommendationRanking {
    private const val RRF_K = 60.0
    private const val QUALITY_FLOOR = 0.20
    private const val TEMPERATURE = 0.15
    private const val MMR_LAMBDA = 0.85

    fun documentFrequency(pool: List<SManga>): Map<String, Int> {
        val result = mutableMapOf<String, Int>()
        pool.forEach { manga ->
            RecommendationMetadata.extractTags(manga)
                .map(TagIdentity::normalizedName)
                .distinct()
                .forEach { tag -> result[tag] = (result[tag] ?: 0) + 1 }
        }
        return result
    }

    fun tagProfile(target: SManga, pool: List<SManga>): TagProfile {
        val tags = RecommendationMetadata.extractTags(target)
        val all = tags.mapTo(linkedSetOf(), TagIdentity::normalizedName)
        val frequency = documentFrequency(pool)
        val count = pool.size.coerceAtLeast(1)
        val core = tags.sortedWith(
            compareByDescending<TagIdentity> { idf(it.normalizedName, frequency, count) }
                .thenBy { tags.indexOf(it) },
        ).take(4).mapTo(linkedSetOf(), TagIdentity::normalizedName)
        return TagProfile(
            allTags = all,
            coreTags = core,
            secondaryTags = all - core,
            routeTags = tags.filter { it.normalizedName in core },
        )
    }

    fun score(
        target: TagProfile,
        candidate: SManga,
        routeRank: Int,
        routeWeight: Double,
        frequency: Map<String, Int>,
        documentCount: Int,
        verified: Boolean,
        authoritative: Boolean = false,
    ): ScoredRecommendation? {
        val candidateTags = RecommendationMetadata.extractTags(candidate)
            .mapTo(linkedSetOf(), TagIdentity::normalizedName)
        if (!authoritative && (target.coreTags.isEmpty() || candidateTags.isEmpty())) return null
        val weightedTarget = target.coreTags.sumOf { idf(it, frequency, documentCount) }
        val matchedCore = target.coreTags.intersect(candidateTags)
        val coverage = if (weightedTarget > 0.0) {
            matchedCore.sumOf { idf(it, frequency, documentCount) } / weightedTarget
        } else {
            0.0
        }
        val union = target.coreTags union candidateTags
        val coreJaccard = if (union.isEmpty()) 0.0 else matchedCore.size.toDouble() / union.size
        val secondaryBonus = if (target.secondaryTags.isEmpty()) {
            0.0
        } else {
            target.secondaryTags.intersect(candidateTags).size.toDouble() / target.secondaryTags.size
        }
        val content = 0.70 * coverage + 0.20 * coreJaccard + 0.10 * secondaryBonus
        val rrf = routeWeight / (RRF_K + routeRank.coerceAtLeast(1))
        val normalizedRrf = (rrf * (RRF_K + 1.0)).coerceIn(0.0, 1.0)
        val score = 0.60 * content + 0.40 * normalizedRrf
        val uncommonSingle = matchedCore.any { (frequency[it] ?: 0) <= documentCount.coerceAtLeast(1) / 10 }
        val accepted = authoritative || verified && when {
            target.coreTags.size == 1 -> matchedCore.isNotEmpty()
            matchedCore.size >= 2 -> true
            uncommonSingle -> coverage >= 0.25
            else -> false
        }
        return if (accepted && score >= QUALITY_FLOOR) {
            ScoredRecommendation(candidate, candidateTags, score)
        } else {
            null
        }
    }

    fun sample(
        candidates: List<ScoredRecommendation>,
        limit: Int,
        exposure: RecommendationExposureSnapshot,
        identity: (SManga) -> RecommendationIdentity,
        random: java.util.Random = SecureRandom(),
    ): List<SManga> {
        val remaining = candidates.distinctBy { identity(it.manga).primaryKey }.toMutableList()
        val selected = mutableListOf<ScoredRecommendation>()
        while (remaining.isNotEmpty() && selected.size < limit) {
            val bestScore = remaining.maxOf(ScoredRecommendation::score)
            val weights = remaining.map { candidate ->
                val diversity = selected.maxOfOrNull { chosen -> jaccard(candidate.tags, chosen.tags) } ?: 0.0
                val mmr = MMR_LAMBDA * candidate.score - (1.0 - MMR_LAMBDA) * diversity
                val shownPenalty = exposure.indexOf(identity(candidate.manga).keys)?.let { index ->
                    1.0 / (2.0 + index)
                } ?: 1.0
                exp((candidate.score - bestScore) / TEMPERATURE) *
                    exp(mmr.coerceIn(-1.0, 1.0)) * shownPenalty
            }
            var needle = random.nextDouble() * weights.sum().coerceAtLeast(1.0e-9)
            var chosenIndex = weights.lastIndex
            for ((index, weight) in weights.withIndex()) {
                needle -= weight
                if (needle <= 0.0) {
                    chosenIndex = index
                    break
                }
            }
            selected += remaining.removeAt(chosenIndex)
        }
        return selected.map(ScoredRecommendation::manga)
    }

    private fun idf(tag: String, frequency: Map<String, Int>, documentCount: Int): Double =
        ln((documentCount.coerceAtLeast(1) + 1.0) / ((frequency[tag] ?: 0) + 1.0)) + 1.0

    private fun jaccard(left: Set<String>, right: Set<String>): Double {
        if (left.isEmpty() || right.isEmpty()) return 0.0
        return left.intersect(right).size.toDouble() / left.union(right).size
    }
}
