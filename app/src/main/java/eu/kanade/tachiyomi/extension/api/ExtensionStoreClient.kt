package eu.kanade.tachiyomi.extension.api

import eu.kanade.tachiyomi.extension.model.Extension
import eu.kanade.tachiyomi.extension.util.ExtensionLoader
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.awaitSuccess
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlinx.serialization.protobuf.ProtoBuf
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okio.BufferedSource
import okio.buffer
import okio.gzip
import yokai.domain.extension.repo.model.ExtensionRepo
import yokai.domain.extension.repo.service.ExtensionRepoMetaDto
import yokai.domain.extension.repo.service.toExtensionRepo

internal class ExtensionStoreClient(
    private val client: OkHttpClient,
    private val json: Json,
    private val protoBuf: ProtoBuf = ProtoBuf,
) {
    suspend fun fetchRepo(repoLocation: String): ExtensionRepo {
        val location = normalizeStoredExtensionRepoLocation(repoLocation)
            ?: throw IllegalArgumentException("Unsupported extension repository URL")
        val resolved = resolveStore(location)
        return when (resolved) {
            is ResolvedStore.Legacy -> resolved.metadata.toExtensionRepo(baseUrl = location)
            is ResolvedStore.V2 -> resolved.store.toExtensionRepo(baseUrl = location)
        }
    }

    suspend fun fetchExtensions(repo: ExtensionRepo): List<Extension.Available> {
        val location = normalizeStoredExtensionRepoLocation(repo.baseUrl)
            ?: throw IllegalArgumentException("Unsupported extension repository URL")
        return when (val resolved = resolveStore(location)) {
            is ResolvedStore.Legacy -> fetchLegacyExtensions(location)
            is ResolvedStore.V2 -> {
                val extensionList = resolved.store.extensionList
                    ?: resolved.store.extensionListUrl?.let {
                        fetchExtensionList(resolveUrl(resolved.indexUrl, it))
                    }
                    ?: return emptyList()
                extensionList.toAvailableExtensions(location, resolved.indexUrl)
            }
        }
    }

    private suspend fun resolveStore(location: String): ResolvedStore {
        if (location.endsWith(".pb", ignoreCase = true)) {
            return ResolvedStore.V2(location, fetchV2Store(location))
        }

        val repoJsonUrl = "$location/repo.json"
        val metadata = json.decodeFromString<ExtensionRepoMetaDto>(
            fetchBytes(repoJsonUrl).decodeToString(),
        )
        return metadata.indexV2?.let { indexUrl ->
            val resolvedIndexUrl = resolveUrl(repoJsonUrl, indexUrl)
            ResolvedStore.V2(resolvedIndexUrl, fetchV2Store(resolvedIndexUrl))
        } ?: ResolvedStore.Legacy(metadata)
    }

    private suspend fun fetchLegacyExtensions(location: String): List<Extension.Available> {
        val indexUrl = "$location/index.min.json"
        return json.decodeFromString<List<ExtensionJsonObject>>(
            fetchBytes(indexUrl).decodeToString(),
        ).toAvailableExtensions(location)
    }

    private suspend fun fetchV2Store(indexUrl: String): ExtensionStoreV2 {
        return decodeV2(fetchBytes(indexUrl))
    }

    private suspend fun fetchExtensionList(indexUrl: String): ExtensionStoreV2.ExtensionList {
        val bytes = fetchBytes(indexUrl)
        return if (bytes.firstNonWhitespaceByte() == JSON_OBJECT_START) {
            json.decodeFromString(bytes.decodeToString())
        } else {
            protoBuf.decodeFromByteArray(bytes)
        }
    }

    private fun decodeV2(bytes: ByteArray): ExtensionStoreV2 {
        return if (bytes.firstNonWhitespaceByte() == JSON_OBJECT_START) {
            json.decodeFromString(bytes.decodeToString())
        } else {
            protoBuf.decodeFromByteArray(bytes)
        }
    }

    private suspend fun fetchBytes(url: String): ByteArray {
        val response = client.newCall(GET(url)).awaitSuccess()
        return response.body.source().decompressIfGzipped().use(BufferedSource::readByteArray)
    }

    private fun ExtensionStoreV2.toExtensionRepo(baseUrl: String): ExtensionRepo {
        return ExtensionRepo(
            baseUrl = baseUrl,
            name = name,
            shortName = badgeLabel.ifBlank { null },
            website = contact.website,
            signingKeyFingerprint = signingKey,
        )
    }

    private fun ExtensionStoreV2.ExtensionList.toAvailableExtensions(
        repoLocation: String,
        indexUrl: String,
    ): List<Extension.Available> {
        return extensions.mapNotNull { extension ->
            val libVersion = extension.extensionLib.toDoubleOrNull() ?: return@mapNotNull null
            if (libVersion !in ExtensionLoader.LIB_VERSION_MIN..ExtensionLoader.LIB_VERSION_MAX) {
                return@mapNotNull null
            }

            val languages = extension.sources.map { it.language }.filter(String::isNotBlank).toSet()
            Extension.Available(
                name = extension.name,
                pkgName = extension.packageName,
                versionName = extension.versionName,
                versionCode = extension.versionCode,
                libVersion = libVersion,
                lang = languages.singleOrNull() ?: "all",
                isNsfw = extension.contentWarning >= ExtensionStoreV2.ContentWarning.MIXED,
                sources = extension.sources.map { source ->
                    Extension.AvailableSource(
                        name = source.name,
                        id = source.id,
                        lang = source.language,
                        baseUrl = source.homeUrl,
                    )
                },
                apkName = resolveUrl(indexUrl, extension.resources.apkUrl),
                iconUrl = resolveUrl(indexUrl, extension.resources.iconUrl),
                repoUrl = repoLocation,
            )
        }
    }

    private fun List<ExtensionJsonObject>.toAvailableExtensions(
        repoUrl: String,
    ): List<Extension.Available> {
        return mapNotNull { extension ->
            val libVersion = extension.extractLibVersion() ?: return@mapNotNull null
            if (libVersion !in ExtensionLoader.LIB_VERSION_MIN..ExtensionLoader.LIB_VERSION_MAX) {
                return@mapNotNull null
            }

            Extension.Available(
                name = extension.name.substringAfter("Tachiyomi: "),
                pkgName = extension.pkg,
                versionName = extension.version,
                versionCode = extension.code,
                libVersion = libVersion,
                lang = extension.lang,
                isNsfw = extension.nsfw == 1,
                sources = extension.sources.orEmpty(),
                apkName = extension.apk,
                iconUrl = "$repoUrl/icon/${extension.pkg}.png",
                repoUrl = repoUrl,
            )
        }
    }

    private fun ExtensionJsonObject.extractLibVersion(): Double? {
        return version.substringBeforeLast('.').toDoubleOrNull()
    }

    private fun resolveUrl(baseUrl: String, value: String): String {
        if (value.toHttpUrlOrNull() != null) return value
        return baseUrl.toHttpUrlOrNull()?.resolve(value)?.toString()
            ?: throw IllegalArgumentException("Invalid extension resource URL")
    }

    private fun BufferedSource.decompressIfGzipped(): BufferedSource {
        val isGzipped = peek().use { peeked ->
            try {
                peeked.readShort().toInt() == GZIP_HEADER
            } catch (_: Exception) {
                false
            }
        }
        return if (isGzipped) gzip().buffer() else this
    }

    private fun ByteArray.firstNonWhitespaceByte(): Byte? {
        return firstOrNull { byte -> !byte.toInt().toChar().isWhitespace() }
    }

    private sealed interface ResolvedStore {
        data class Legacy(val metadata: ExtensionRepoMetaDto) : ResolvedStore
        data class V2(val indexUrl: String, val store: ExtensionStoreV2) : ResolvedStore
    }

    private companion object {
        const val JSON_OBJECT_START = 0x7B.toByte()
        const val GZIP_HEADER = 0x1F8B
    }
}

internal fun normalizeExtensionRepoLocation(repoUrl: String): String? {
    val url = repoUrl.trim().trimEnd('/').toHttpUrlOrNull() ?: return null
    if (!url.isHttps) return null

    val normalized = url.toString().trimEnd('/')
    return when {
        normalized.endsWith("/index.min.json", ignoreCase = true) ->
            normalized.dropLast("/index.min.json".length)
        normalized.endsWith("/repo.json", ignoreCase = true) ->
            normalized.dropLast("/repo.json".length)
        normalized.endsWith(".pb", ignoreCase = true) -> normalized
        else -> null
    }
}

private fun normalizeStoredExtensionRepoLocation(repoUrl: String): String? {
    normalizeExtensionRepoLocation(repoUrl)?.let { return it }
    val url = repoUrl.trim().trimEnd('/').toHttpUrlOrNull() ?: return null
    if (!url.isHttps) return null
    return url.toString().trimEnd('/')
}
