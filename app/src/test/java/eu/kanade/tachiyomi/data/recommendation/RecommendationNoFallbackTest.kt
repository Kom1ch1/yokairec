package eu.kanade.tachiyomi.data.recommendation

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.io.path.readText

class RecommendationNoFallbackTest {

    @Test
    fun `recommendation production code cannot call generic fallback feeds or force latest sorting`() {
        val sourceRoot = sequenceOf(
            Path.of("src/main/java/eu/kanade/tachiyomi/data/recommendation"),
            Path.of("app/src/main/java/eu/kanade/tachiyomi/data/recommendation"),
        ).first(Files::isDirectory)

        val productionCode = Files.walk(sourceRoot).use { paths ->
            paths
                .filter { Files.isRegularFile(it) && it.extension == "kt" }
                .map { it.readText() }
                .toList()
                .joinToString("\n")
        }

        listOf(
            "getPopularManga(",
            "getLatestUpdates(",
            "popularRank",
            "preferFreshRecommendationSort",
        ).forEach { forbidden ->
            assertFalse(productionCode.contains(forbidden), "Forbidden recommendation fallback: $forbidden")
        }
    }
}
