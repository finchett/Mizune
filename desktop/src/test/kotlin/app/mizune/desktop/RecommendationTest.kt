package app.mizune.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class RecommendationTest {
    private val first = File("Episode 01.mkv")
    private val second = File("Episode 02.mkv")

    @Test fun recommendationFollowsTheTarget() {
        val scores = mapOf(first to 89, second to 98)
        assertNull(closestVideo(emptyMap(), 90))
        assertEquals(first, closestVideo(scores, 90))
        assertEquals(second, closestVideo(scores, 100))
    }

    @Test fun tiesPreferFamiliarityThenPathRegardlessOfScanOrder() {
        assertEquals(second, closestVideo(mapOf(first to 89, second to 91), 90))
        assertEquals(first, closestVideo(mapOf(second to 90, first to 90), 90))
    }
}
