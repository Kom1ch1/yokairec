package eu.kanade.tachiyomi.data.recommendation

import eu.kanade.tachiyomi.source.model.SManga
import java.net.URI
import java.text.Normalizer
import java.util.Locale

/**
 * Source-neutral normalization. Display strings remain untouched; normalized values are used only
 * for matching and ranking.
 */
internal object RecommendationMetadata {
    private val creatorSeparator = Regex("""\s*(?:,|;|\r?\n|、|，|；|\||/)\s*""")
    private val tagSeparator = Regex("""\s*(?:,|;|\r?\n|\t|、|，|；|\||/|／|•|・)\s*""")
    private val words = Regex("""[\p{L}\p{N}][\p{L}\p{N}_+\-]{0,48}""")
    private val spaces = Regex("""\s+""")
    private val punctuation = Regex("""[\p{P}\p{S}\s]+""")
    private val explicitGroup = Regex(
        """^(?:circle|group|studio|collective|社团|社團|サークル|グループ|同人サークル|서클|그룹|동인서클)\s*[:：]\s*""",
        RegexOption.IGNORE_CASE,
    )
    private val structuredTags = Regex(
        """(?im)^\s*[•▪●·・*\-]?\s*(?:genre|tag|category|female|male|mixed|other|parody|character|类型|類型|标签|標籤|题材|題材|分类|分類|ジャンル|タグ|カテゴリ|カテゴリー|장르|태그|카테고리)\s*[:：]\s*(.+)$""",
    )
    private val angleTag = Regex("""<([^<>\r\n]{1,80})>""")
    private val seriesPrefix = Regex(
        """^(?:series|franchise|parody|系列|原作|シリーズ|パロディ|시리즈|원작)\s*[:：]\s*(.+)$""",
        RegexOption.IGNORE_CASE,
    )
    private val edition = Regex(
        """[\[（(【]\s*(?:official|digital|web|translated|translation|english|chinese|japanese|korean|简体|簡體|繁体|繁體|中文|汉化|漢化|翻译|翻譯|日文|韩文|韓文|公式|デジタル|翻訳|번역)[^]）)】]*[]）)】]""",
        RegexOption.IGNORE_CASE,
    )
    private val volume = Regex("""(?:\s+|[-–—:：])(?:vol(?:ume)?|book|part|season|第)\s*[0-9一二三四五六七八九十]+(?:卷|巻|部|季)?\s*$""", RegexOption.IGNORE_CASE)
    private val trackers = setOf("gclid", "fbclid")

    private val traditionalFold = mapOf(
        '愛' to '爱', '歡' to '欢', '樂' to '乐', '學' to '学', '園' to '园',
        '戀' to '恋', '懸' to '悬', '驚' to '惊', '險' to '险', '輕' to '轻',
        '鬆' to '松', '劇' to '剧', '歷' to '历', '體' to '体', '運' to '运',
        '動' to '动', '機' to '机', '靈' to '灵', '戰' to '战', '爭' to '争',
        '俠' to '侠', '後' to '后', '宮' to '宫', '異' to '异', '復' to '复',
        '國' to '国', '連' to '连', '載' to '载', '結' to '结', '臺' to '台',
        '灣' to '湾', '歐' to '欧', '類' to '类', '標' to '标', '籤' to '签',
        '別' to '别', '區' to '区', '語' to '语', '長' to '长', '讀' to '读',
        '軍' to '军', '鬥' to '斗', '轉' to '转', '氣' to '气', '術' to '术',
        '親' to '亲', '兒' to '儿', '陰' to '阴', '陽' to '阳', '蘿' to '萝',
    )

    private val aliasGroups = mapOf(
        "romance" to setOf("romance", "romantic", "love", "爱情", "恋爱", "戀愛", "ロマンス", "恋愛", "연애", "로맨스"),
        "comedy" to setOf("comedy", "funny", "humor", "humour", "喜剧", "歡樂向", "欢乐向", "搞笑", "轻松", "輕鬆", "コメディ", "ギャグ", "ほのぼの", "코미디", "개그"),
        "school_life" to setOf("school", "school life", "campus", "校园", "校園", "校园生活", "学园", "學園", "学園", "学校生活", "학교", "학원"),
        "action" to setOf("action", "动作", "動作", "アクション", "액션"),
        "adventure" to setOf("adventure", "冒险", "冒險", "冒険", "모험"),
        "drama" to setOf("drama", "剧情", "劇情", "ドラマ", "드라마"),
        "fantasy" to setOf("fantasy", "奇幻", "魔幻", "ファンタジー", "판타지"),
        "mystery" to setOf("mystery", "detective", "悬疑", "懸疑", "推理", "ミステリー", "ミステリ", "미스터리"),
        "thriller" to setOf("thriller", "suspense", "惊悚", "驚悚", "サスペンス", "スリラー", "스릴러"),
        "horror" to setOf("horror", "恐怖", "ホラー", "공포"),
        "slice_of_life" to setOf("slice of life", "daily life", "日常", "日常系", "生活", "일상"),
        "supernatural" to setOf("supernatural", "灵异", "靈異", "超自然", "オカルト", "超常現象", "초자연"),
        "historical" to setOf("historical", "history", "历史", "歷史", "歴史", "時代劇", "역사"),
        "psychological" to setOf("psychological", "psychology", "心理", "サイコロジカル", "심리"),
        "sports" to setOf("sports", "体育", "體育", "运动", "運動", "スポーツ", "스포츠"),
        "music" to setOf("music", "音乐", "音樂", "音楽", "음악"),
        "martial_arts" to setOf("martial arts", "武侠", "武俠", "武术", "武術", "格闘技", "무협", "무술"),
        "science_fiction" to setOf("science fiction", "sci fi", "sci-fi", "sf", "科幻", "サイエンスフィクション", "공상과학"),
        "isekai" to setOf("isekai", "异世界", "異世界", "異世界転生", "異世界もの", "이세계"),
        "reincarnation" to setOf("reincarnation", "重生", "转生", "轉生", "転生", "환생"),
        "office" to setOf("office", "workplace", "职场", "職場", "オフィス", "会社員", "직장"),
    ).mapValues { (_, values) -> values.mapTo(hashSetOf(), ::basicNormalize) }

    private val aliases = buildMap {
        aliasGroups.forEach { (canonical, values) ->
            values.forEach { value -> put(value, canonical) }
        }
    }

    fun normalize(value: String): String = basicNormalize(value)

    fun extractCreators(manga: SManga): List<CreatorIdentity> {
        return sequenceOf(manga.author, manga.artist)
            .filterNotNull()
            .flatMap { it.split(creatorSeparator).asSequence() }
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .map { raw ->
                val display = explicitGroup.replace(raw, "").trim()
                CreatorIdentity(display, normalize(display))
            }
            .filter { it.normalizedName.isNotBlank() }
            .distinctBy(CreatorIdentity::normalizedName)
            .toList()
    }

    fun extractTags(manga: SManga): List<TagIdentity> {
        val values = buildList {
            manga.genre?.split(tagSeparator)?.let(::addAll)
            manga.description.orEmpty().lineSequence().forEach { line ->
                structuredTags.find(line)?.groupValues?.getOrNull(1)?.let { payload ->
                    val angled = angleTag.findAll(payload).map { it.groupValues[1] }.toList()
                    if (angled.isNotEmpty()) addAll(angled) else addAll(payload.split(tagSeparator))
                }
            }
        }
        return values.asSequence()
            .flatMap { splitKnownFragments(it).asSequence() }
            .map { TagIdentity(it.trim(), canonicalTag(it)) }
            .filter { it.normalizedName.isNotBlank() }
            .distinctBy(TagIdentity::normalizedName)
            .toList()
    }

    fun identity(sourceId: Long, manga: SManga): RecommendationIdentity {
        val creators = extractCreators(manga).mapTo(linkedSetOf(), CreatorIdentity::normalizedName)
        val series = extractTags(manga).mapNotNullTo(linkedSetOf()) { tag ->
            seriesPrefix.matchEntire(tag.displayName)?.groupValues?.getOrNull(1)?.let(::normalize)
        }
        val exactTitle = normalize(manga.title)
        return RecommendationIdentity(
            sourceId = sourceId,
            canonicalUrl = canonicalUrl(manga.url),
            exactTitle = exactTitle,
            baseTitle = normalize(volume.replace(edition.replace(manga.title, " "), " ")),
            creators = creators,
            cover = manga.thumbnail_url?.let(::canonicalUrl),
            series = series,
        )
    }

    fun sameWork(left: RecommendationIdentity, right: RecommendationIdentity): Boolean {
        if (left.sourceId != right.sourceId) return false
        if (left.canonicalUrl.isNotBlank() && left.canonicalUrl == right.canonicalUrl) return true
        val creatorOverlap = left.creators.intersect(right.creators).isNotEmpty()
        if (left.exactTitle.isNotBlank() && left.exactTitle == right.exactTitle && creatorOverlap) return true
        if (left.baseTitle.isBlank() || left.baseTitle != right.baseTitle || !creatorOverlap) return false
        return left.series.intersect(right.series).isNotEmpty() ||
            (left.cover != null && left.cover == right.cover)
    }

    fun canonicalUrl(value: String): String {
        val raw = value.trim()
        if (raw.isBlank()) return ""
        return runCatching {
            val uri = URI(raw)
            val query = uri.rawQuery.orEmpty().split('&')
                .filter(String::isNotBlank)
                .mapNotNull { part ->
                    val name = part.substringBefore('=').lowercase(Locale.ROOT)
                    if (name.startsWith("utm_") || name in trackers) null else part
                }
                .sorted()
                .joinToString("&")
                .ifBlank { null }
            URI(
                uri.scheme?.lowercase(Locale.ROOT),
                uri.userInfo,
                uri.host?.lowercase(Locale.ROOT),
                uri.port,
                uri.path?.trimEnd('/').orEmpty().ifBlank { "/" },
                query,
                null,
            ).toString()
        }.getOrElse {
            raw.substringBefore('#').trimEnd('/')
        }
    }

    private fun splitKnownFragments(raw: String): List<String> {
        val clean = raw.trim()
        if (clean.isBlank()) return emptyList()
        val whole = canonicalTag(clean)
        if (whole in aliasGroups) return listOf(clean)
        val fragments = words.findAll(clean).map { it.value }.toList()
        val known = fragments.filter { canonicalTag(it) in aliasGroups }
        return when {
            known.isNotEmpty() -> known
            else -> listOf(clean)
        }
    }

    private fun canonicalTag(value: String): String {
        val normalized = basicNormalize(value)
        return aliases[normalized] ?: normalized
    }

    private fun basicNormalize(value: String): String {
        val folded = Normalizer.normalize(value, Normalizer.Form.NFKC)
            .lowercase(Locale.ROOT)
            .map { traditionalFold[it] ?: it }
            .joinToString("")
        return punctuation.replace(folded, " ").replace(spaces, " ").trim()
    }
}
