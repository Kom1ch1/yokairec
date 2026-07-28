package eu.kanade.tachiyomi.data.recommendation

import co.touchlab.kermit.Logger
import eu.kanade.tachiyomi.data.preference.PreferencesHelper
import eu.kanade.tachiyomi.data.track.TrackManager
import eu.kanade.tachiyomi.network.HttpException
import eu.kanade.tachiyomi.source.CatalogueSource
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.model.SManga
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.LinkedHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import yokai.domain.manga.interactor.GetManga

class MangaRecommendationRepository(
    private val preferences: PreferencesHelper = Injekt.get(),
    private val getManga: GetManga = Injekt.get(),
    private val trackManager: TrackManager = Injekt.get(),
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val policies = RecommendationSourcePolicyStore(preferences)
    private val scheduler = RecommendationRequestScheduler(preferences, nowMillis = now)
    private val exposure = RecommendationExposureStore.shared

    fun observe(
        source: Source,
        manga: SManga,
        forceRefresh: Boolean = false,
        navigationAncestors: Set<String> = emptySet(),
        aniListId: Long? = null,
    ): Flow<RecommendationRows> = channelFlow {
        val policy = policies.get(source.id)
        if (source !is CatalogueSource || !policy.enabled || manga.url.isBlank()) {
            send(RecommendationRows(isFinal = true))
            return@channelFlow
        }

        val budget = RequestBudget(12)
        val rateLimited = AtomicBoolean(false)
        val targetManga = if (RecommendationMetadata.extractTags(manga).isEmpty()) {
            withTimeoutOrNull(8_000L) {
                hydrateIfNeeded(
                    source = source,
                    manga = manga,
                    needsDetails = true,
                    policy = policy,
                    budget = budget,
                    detailBudget = RequestBudget(1),
                    rateLimited = rateLimited,
                )
            } ?: manga
        } else {
            manga
        }

        val targetIdentity = RecommendationMetadata.identity(source.id, targetManga)
        val cacheKey = CacheKey(source.id, targetIdentity.canonicalUrl, fingerprint(targetManga))
        if (!forceRefresh) {
            RecommendationResultCache.get(cacheKey, now())?.let {
                send(it.copy(isFinal = true))
                return@channelFlow
            }
        }

        val currentJob = coroutineContext[Job]
        if (currentJob != null) RecommendationTaskRegistry.register(source.id, currentJob)
        val excluded = navigationAncestors + targetIdentity.keys
        val keywords = RecommendationKeywordFilter.parse(preferences.recommendationKeywordFilter().get())
        val localPool = runCatching {
            getManga.awaitRecommendationCandidates(source.id, targetManga.url)
                .map { it.copy() }
                .filter { RecommendationKeywordFilter.accepts(it, keywords) }
        }.getOrElse {
            Logger.w(it) { "Unable to load local recommendation candidates" }
            emptyList()
        }
        val targetCreators = RecommendationMetadata.extractCreators(targetManga)
            .mapTo(linkedSetOf(), CreatorIdentity::normalizedName)
        val profile = RecommendationRanking.tagProfile(targetManga, localPool)
        val frequency = RecommendationRanking.documentFrequency(localPool)
        val exposureSnapshot = exposure.snapshot(source.id)
        val creatorDetailBudget = RequestBudget(2)
        val similarDetailBudget = RequestBudget(4)

        fun allowed(item: SManga): Boolean {
            val identity = RecommendationMetadata.identity(source.id, item)
            return item.url.isNotBlank() &&
                RecommendationKeywordFilter.accepts(item, keywords) &&
                identity.keys.intersect(excluded).isEmpty() &&
                !RecommendationMetadata.sameWork(identity, targetIdentity)
        }

        fun creatorMatches(item: SManga): Boolean {
            if (targetCreators.isEmpty()) return false
            val creators = RecommendationMetadata.extractCreators(item)
                .mapTo(hashSetOf(), CreatorIdentity::normalizedName)
            return creators.intersect(targetCreators).isNotEmpty()
        }

        fun dedupe(items: List<SManga>): List<SManga> {
            val result = mutableListOf<SManga>()
            items.forEach { item ->
                if (allowed(item) && result.none {
                        RecommendationMetadata.sameWork(
                            RecommendationMetadata.identity(source.id, it),
                            RecommendationMetadata.identity(source.id, item),
                        )
                    }
                ) {
                    result += item
                }
            }
            return result
        }

        fun scoreSimilar(candidates: List<RecommendationCandidate>): List<ScoredRecommendation> {
            return candidates.mapNotNull { candidate ->
                if (!allowed(candidate.manga)) return@mapNotNull null
                RecommendationRanking.score(
                    target = profile,
                    candidate = candidate.manga,
                    routeRank = candidate.routeRank,
                    routeWeight = candidate.routeWeight,
                    frequency = frequency,
                    documentCount = localPool.size,
                    verified = candidate.verified,
                    authoritative = candidate.authoritative,
                )
            }.sortedByDescending(ScoredRecommendation::score)
        }

        val localCreator = RecommendationRanking.sample(
            candidates = dedupe(localPool.filter(::creatorMatches)).map {
                ScoredRecommendation(it, emptySet(), 0.5)
            },
            limit = 10,
            exposure = exposureSnapshot,
            identity = { RecommendationMetadata.identity(source.id, it) },
        )
        val localSimilarScored = scoreSimilar(
            localPool.mapIndexed { index, item ->
                RecommendationCandidate(item, index + 1, 0.8, verified = true)
            },
        )
        val localSimilar = RecommendationRanking.sample(
            candidates = localSimilarScored,
            limit = 10,
            exposure = exposureSnapshot,
            identity = { RecommendationMetadata.identity(source.id, it) },
        ).filterNot { candidate ->
            localCreator.any {
                RecommendationMetadata.sameWork(
                    RecommendationMetadata.identity(source.id, it),
                    RecommendationMetadata.identity(source.id, candidate),
                )
            }
        }
        var published = RecommendationRows(localCreator, localSimilar)
        if (localCreator.isNotEmpty() || localSimilar.isNotEmpty()) {
            exposure.record(
                source.id,
                (published.creatorWorks + published.similarManga)
                    .map { RecommendationMetadata.identity(source.id, it) },
            )
            send(published)
        }

        val networkCreator = mutableListOf<SManga>()
        val networkSimilar = mutableListOf<RecommendationCandidate>()
        val publishMutex = Mutex()

        suspend fun publishSimilarCandidates() {
            publishMutex.withLock {
                val scored = scoreSimilar(
                    localSimilarScored.mapIndexed { index, item ->
                        RecommendationCandidate(item.manga, index + 1, 0.8, true)
                    } + networkSimilar,
                )
                val sampled = RecommendationRanking.sample(
                    candidates = scored,
                    limit = 10,
                    exposure = exposureSnapshot,
                    identity = { RecommendationMetadata.identity(source.id, it) },
                )
                val withoutCreator = sampled.filter { candidate ->
                    published.creatorWorks.none {
                        RecommendationMetadata.sameWork(
                            RecommendationMetadata.identity(source.id, it),
                            RecommendationMetadata.identity(source.id, candidate),
                        )
                    }
                }
                val appended = appendWithoutReplacing(
                    previous = published.similarManga,
                    candidates = withoutCreator,
                    sourceId = source.id,
                    limit = 10,
                )
                if (appended.size > published.similarManga.size) {
                    published = published.copy(similarManga = appended)
                    exposure.record(
                        source.id,
                        (published.creatorWorks + published.similarManga)
                            .map { RecommendationMetadata.identity(source.id, it) },
                    )
                    send(published)
                }
            }
        }

        if (scheduler.cooldownUntil(source.id) > 0L) {
            val final = published.copy(isFinal = true)
            send(final)
            RecommendationResultCache.put(cacheKey, final, now())
            return@channelFlow
        }

        // The row is progressive, so a longer background deadline does not delay cards that are
        // already verified. Some sources regularly need more than eight seconds for a details
        // request followed by a search; cancelling at that point produced a permanently empty row.
        val hardTimeout = 20_000L
        val completed = withTimeoutOrNull(hardTimeout) {
            supervisorScope {
                val creatorJob = launch {
                    targetCreators.take(2).forEach { creator ->
                        if (rateLimited.get() || networkCreator.size >= 24) return@forEach
                        val route = runCatching {
                            val identity = RecommendationMetadata.extractCreators(targetManga)
                                .firstOrNull { it.normalizedName == creator }
                                ?: CreatorIdentity(creator, creator)
                            RecommendationFilterRouter.routeCreator(source.getFilterList(), identity)
                        }.getOrElse {
                            RoutedFilters(source.getFilterList(), creator, false)
                        }
                        val page = request(source, policy, budget, rateLimited) {
                            source.getSearchManga(1, route.query, route.filters)
                        } ?: return@forEach
                        page.mangas.take(12).forEach { result ->
                            val hydrated = hydrateIfNeeded(
                                source = source,
                                manga = result,
                                needsDetails = RecommendationMetadata.extractCreators(result).isEmpty(),
                                policy = policy,
                                budget = budget,
                                detailBudget = creatorDetailBudget,
                                rateLimited = rateLimited,
                            )
                            if (hydrated != null && creatorMatches(hydrated) && allowed(hydrated)) {
                                publishMutex.withLock {
                                    val identity = RecommendationMetadata.identity(source.id, hydrated)
                                    val alreadyShownAsSimilar = published.similarManga.any {
                                        RecommendationMetadata.sameWork(
                                            RecommendationMetadata.identity(source.id, it),
                                            identity,
                                        )
                                    }
                                    if (!alreadyShownAsSimilar) {
                                        networkCreator += hydrated
                                        val mergedCreator = dedupe(published.creatorWorks + networkCreator).take(10)
                                        if (mergedCreator.size > published.creatorWorks.size) {
                                            published = published.copy(creatorWorks = mergedCreator)
                                            exposure.record(
                                                source.id,
                                                (published.creatorWorks + published.similarManga)
                                                    .map { RecommendationMetadata.identity(source.id, it) },
                                            )
                                            send(published)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                val similarJob = launch {
                    if (aniListId != null && !rateLimited.get()) {
                        val recommendations = withTimeoutOrNull(4_000L) {
                            trackManager.aniList.recommendationTitles(aniListId)
                        }.orEmpty()
                        recommendations.take(4).forEachIndexed { recommendationIndex, aliases ->
                            if (rateLimited.get()) return@forEachIndexed
                            val normalizedAliases = aliases.mapTo(hashSetOf(), RecommendationMetadata::normalize)
                            val query = aliases.firstOrNull().orEmpty()
                            if (query.isBlank()) return@forEachIndexed
                            val filters = runCatching { source.getFilterList() }.getOrNull() ?: return@forEachIndexed
                            val page = request(source, policy, budget, rateLimited) {
                                source.getSearchManga(1, query, filters)
                            } ?: return@forEachIndexed
                            val exactMatches = page.mangas.filter {
                                RecommendationMetadata.normalize(it.title) in normalizedAliases
                            }
                            if (exactMatches.size != 1) return@forEachIndexed
                            val result = exactMatches.single()
                            val hydrated = hydrateIfNeeded(
                                source = source,
                                manga = result,
                                needsDetails = RecommendationMetadata.extractTags(result).isEmpty(),
                                policy = policy,
                                budget = budget,
                                detailBudget = similarDetailBudget,
                                rateLimited = rateLimited,
                            ) ?: result
                            networkSimilar += RecommendationCandidate(
                                manga = hydrated,
                                routeRank = recommendationIndex + 1,
                                routeWeight = 1.0,
                                verified = true,
                                authoritative = true,
                            )
                            publishSimilarCandidates()
                        }
                    }
                    profile.routeTags.take(2).forEachIndexed { routeIndex, route ->
                        if (rateLimited.get() || networkSimilar.size >= 48) return@forEachIndexed
                        val routed = runCatching {
                            RecommendationFilterRouter.routeTag(source.getFilterList(), route)
                        }.getOrElse {
                            RoutedFilters(source.getFilterList(), route.displayName, false)
                        }
                        val page = request(source, policy, budget, rateLimited) {
                            source.getSearchManga(1, routed.query, routed.filters)
                        } ?: return@forEachIndexed
                        page.mangas.take(24).forEachIndexed { itemIndex, result ->
                            val hydrated = hydrateIfNeeded(
                                source = source,
                                manga = result,
                                needsDetails = RecommendationMetadata.extractTags(result).isEmpty(),
                                policy = policy,
                                budget = budget,
                                detailBudget = similarDetailBudget,
                                rateLimited = rateLimited,
                            ) ?: if (routed.strongEvidence) result else return@forEachIndexed
                            val verifiedManga = if (
                                routed.strongEvidence && RecommendationMetadata.extractTags(hydrated).isEmpty()
                            ) {
                                hydrated.copy().apply { genre = route.displayName }
                            } else {
                                hydrated
                            }
                            networkSimilar += RecommendationCandidate(
                                manga = verifiedManga,
                                routeRank = routeIndex * 24 + itemIndex + 1,
                                routeWeight = 0.8,
                                verified = routed.strongEvidence ||
                                    RecommendationMetadata.extractTags(verifiedManga).isNotEmpty(),
                            )
                            publishSimilarCandidates()
                        }
                    }
                }
                creatorJob.join()
                similarJob.join()
            }
            true
        } ?: false

        val final = published.copy(isFinal = true)
        exposure.record(
            source.id,
            (final.creatorWorks + final.similarManga).map { RecommendationMetadata.identity(source.id, it) },
        )
        RecommendationResultCache.put(cacheKey, final, now())
        send(final)
        Logger.d {
            "Recommendation lookup source=${source.id} local=${localPool.size} " +
                "targetTags=${profile.allTags.size} routes=${profile.routeTags.size} " +
                "creator=${final.creatorWorks.size} similar=${final.similarManga.size} " +
                "requests=${budget.usedCount} completed=$completed"
        }
    }

    private suspend fun <T> request(
        source: Source,
        policy: RecommendationSourcePolicy,
        budget: RequestBudget,
        rateLimited: AtomicBoolean,
        block: suspend () -> T,
    ): T? {
        if (rateLimited.get() || !budget.tryAcquire()) return null
        return try {
            scheduler.request(source.id, policy.minRequestIntervalMillis, block)
                .also { scheduler.recordSuccess(source.id) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: HttpException) {
            if (e.code == 429) {
                rateLimited.set(true)
                scheduler.recordRateLimit(source.id, parseRetryAfter(e.retryAfter))
            }
            Logger.w(e) { "Recommendation source request failed" }
            null
        } catch (e: RecommendationCoolingDown) {
            rateLimited.set(true)
            null
        } catch (e: Exception) {
            Logger.w(e) { "Recommendation source request failed" }
            null
        }
    }

    private suspend fun hydrateIfNeeded(
        source: Source,
        manga: SManga,
        needsDetails: Boolean,
        policy: RecommendationSourcePolicy,
        budget: RequestBudget,
        detailBudget: RequestBudget,
        rateLimited: AtomicBoolean,
    ): SManga? {
        if (!needsDetails) return manga
        if (!detailBudget.tryAcquire()) return null
        val detail = request(source, policy, budget, rateLimited) {
            source.getMangaDetails(manga.copy())
        } ?: return null
        return mergeIdentity(manga, detail)
    }

    private fun mergeIdentity(search: SManga, detail: SManga): SManga {
        return search.copy().also { merged ->
            merged.author = detail.author ?: search.author
            merged.artist = detail.artist ?: search.artist
            merged.description = detail.description ?: search.description
            merged.genre = detail.genre ?: search.genre
            merged.thumbnail_url = detail.thumbnail_url ?: search.thumbnail_url
            merged.status = detail.status.takeIf { it != SManga.UNKNOWN } ?: search.status
            merged.initialized = true
        }
    }

    private fun appendWithoutReplacing(
        previous: List<SManga>,
        candidates: List<SManga>,
        sourceId: Long,
        limit: Int,
    ): List<SManga> {
        val result = previous.toMutableList()
        candidates.forEach { candidate ->
            if (result.size >= limit) return@forEach
            val identity = RecommendationMetadata.identity(sourceId, candidate)
            if (result.none {
                    RecommendationMetadata.sameWork(
                        RecommendationMetadata.identity(sourceId, it),
                        identity,
                    )
                }
            ) {
                result += candidate
            }
        }
        return result
    }

    private fun fingerprint(manga: SManga): String = listOf(
        manga.author,
        manga.artist,
        manga.genre,
        manga.title,
    ).joinToString("|").hashCode().toString()

    private fun parseRetryAfter(value: String?): Long? {
        val raw = value?.trim()?.takeIf(String::isNotBlank) ?: return null
        raw.toLongOrNull()?.let { return it.coerceAtLeast(0L) * 1_000L }
        val instant = runCatching {
            ZonedDateTime.parse(raw, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant()
        }.getOrNull() ?: return null
        return (instant.toEpochMilli() - now()).coerceAtLeast(0L)
    }

    private class RequestBudget(private val max: Int) {
        private val used = AtomicInteger()
        val usedCount: Int
            get() = used.get().coerceAtMost(max)

        fun tryAcquire(): Boolean {
            while (true) {
                val current = used.get()
                if (current >= max) return false
                if (used.compareAndSet(current, current + 1)) return true
            }
        }
    }

    private data class CacheKey(
        val sourceId: Long,
        val url: String,
        val fingerprint: String,
    )

    private object RecommendationResultCache {
        private data class Entry(val rows: RecommendationRows, val expiresAt: Long)
        private val values = object : LinkedHashMap<CacheKey, Entry>(128, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<CacheKey, Entry>): Boolean = size > 100
        }

        @Synchronized
        fun get(key: CacheKey, now: Long): RecommendationRows? {
            val entry = values[key] ?: return null
            if (entry.expiresAt <= now) {
                values.remove(key)
                return null
            }
            return entry.rows
        }

        @Synchronized
        fun put(key: CacheKey, rows: RecommendationRows, now: Long) {
            val ttl = if (rows.creatorWorks.isEmpty() && rows.similarManga.isEmpty()) 15 * 60_000L else 6 * 60 * 60_000L
            values[key] = Entry(rows, now + ttl)
        }
    }
}
