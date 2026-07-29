package eu.kanade.tachiyomi.extension.api

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToByteArray
import kotlinx.serialization.json.Json
import kotlinx.serialization.protobuf.ProtoBuf
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.GzipSink
import okio.buffer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class ExtensionStoreClientTest {

    @Test
    fun `legacy repository discovers v2 protobuf index and maps compatible extensions`() = runTest {
        val index = ExtensionStoreV2(
            name = "Test store",
            badgeLabel = "TEST",
            signingKey = "fingerprint",
            contact = ExtensionStoreV2.Contact("https://example.com"),
            extensionList = ExtensionStoreV2.ExtensionList(
                listOf(
                    extension(name = "Compatible", extensionLib = "1.4"),
                    extension(name = "Future", extensionLib = "1.6"),
                ),
            ),
        )
        val indexBytes = gzip(ProtoBuf.encodeToByteArray(index))
        val repoJson = """
            {
              "index_v2": "https://repo.example/index.pb",
              "meta": {
                "name": "Legacy name",
                "shortName": "OLD",
                "website": "https://old.example",
                "signingKeyFingerprint": "old-fingerprint"
              }
            }
        """.trimIndent().encodeToByteArray()
        val requested = mutableListOf<String>()
        val client = client { url ->
            requested += url
            when (url) {
                "https://repo.example/repo.json" -> repoJson
                "https://repo.example/index.pb" -> indexBytes
                else -> error("Unexpected URL: $url")
            }
        }
        val service = ExtensionStoreClient(client, Json { ignoreUnknownKeys = true })

        val repo = service.fetchRepo("https://repo.example/index.min.json")
        val extensions = service.fetchExtensions(repo)

        assertEquals("https://repo.example", repo.baseUrl)
        assertEquals("Test store", repo.name)
        assertEquals("fingerprint", repo.signingKeyFingerprint)
        assertEquals(listOf("Compatible"), extensions.map { it.name })
        assertEquals("https://cdn.example/compatible.apk", extensions.single().apkName)
        assertEquals("https://cdn.example/compatible.png", extensions.single().iconUrl)
        assertEquals("https://repo.example", extensions.single().repoUrl)
        assertEquals(2, requested.count { it.endsWith("/repo.json") })
        assertEquals(2, requested.count { it.endsWith("/index.pb") })
    }

    @Test
    fun `legacy json repository remains supported`() = runTest {
        val repoJson = """
            {
              "meta": {
                "name": "Legacy store",
                "shortName": "LEG",
                "website": "https://legacy.example",
                "signingKeyFingerprint": "legacy-fingerprint"
              }
            }
        """.trimIndent().encodeToByteArray()
        val indexJson = """
            [
              {
                "name": "Tachiyomi: Legacy source",
                "pkg": "eu.kanade.tachiyomi.extension.en.legacy",
                "apk": "legacy.apk",
                "lang": "en",
                "code": 2,
                "version": "1.4.2",
                "nsfw": 0,
                "sources": []
              }
            ]
        """.trimIndent().encodeToByteArray()
        val client = client { url ->
            when (url) {
                "https://legacy.example/repo.json" -> repoJson
                "https://legacy.example/index.min.json" -> indexJson
                else -> error("Unexpected URL: $url")
            }
        }
        val service = ExtensionStoreClient(client, Json { ignoreUnknownKeys = true })

        val repo = service.fetchRepo("https://legacy.example/repo.json")
        val extensions = service.fetchExtensions(repo)

        assertEquals("Legacy store", repo.name)
        assertEquals("Legacy source", extensions.single().name)
        assertEquals("legacy.apk", extensions.single().apkName)
        assertEquals("https://legacy.example/icon/eu.kanade.tachiyomi.extension.en.legacy.png", extensions.single().iconUrl)
    }

    @Test
    fun `repository URL normalization accepts supported secure index formats`() {
        assertEquals(
            "https://repo.example/path",
            normalizeExtensionRepoLocation("https://repo.example/path/index.min.json"),
        )
        assertEquals(
            "https://repo.example/path",
            normalizeExtensionRepoLocation("https://repo.example/path/repo.json"),
        )
        assertEquals(
            "https://repo.example/path/index.pb",
            normalizeExtensionRepoLocation("https://repo.example/path/index.pb"),
        )
        assertNull(normalizeExtensionRepoLocation("http://repo.example/path/index.pb"))
        assertNull(normalizeExtensionRepoLocation("https://repo.example/path/catalog.json"))
    }

    private fun extension(
        name: String,
        extensionLib: String,
    ) = ExtensionStoreV2.Extension(
        name = name,
        packageName = "eu.kanade.tachiyomi.extension.en.${name.lowercase()}",
        resources = ExtensionStoreV2.Resources(
            apkUrl = "https://cdn.example/${name.lowercase()}.apk",
            iconUrl = "https://cdn.example/${name.lowercase()}.png",
        ),
        extensionLib = extensionLib,
        versionCode = 1,
        versionName = "$extensionLib.1",
        sources = listOf(
            ExtensionStoreV2.Source(
                id = 1,
                name = name,
                language = "en",
                homeUrl = "https://source.example",
            ),
        ),
    )

    private fun client(responseFor: (String) -> ByteArray): OkHttpClient {
        return OkHttpClient.Builder()
            .addInterceptor(
                Interceptor { chain ->
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(
                            responseFor(chain.request().url.toString())
                                .toResponseBody("application/octet-stream".toMediaType()),
                        )
                        .build()
                },
            )
            .build()
    }

    private fun gzip(bytes: ByteArray): ByteArray {
        val buffer = Buffer()
        GzipSink(buffer).buffer().use { it.write(bytes) }
        return buffer.readByteArray()
    }
}
