package com.sharathcm17.talkies

import org.junit.Assert.*
import org.junit.Test

class LogicTest {
    private fun v(name: String, size: Long = 1, date: Long = 0, dur: Long = 100_000, folder: String = "Camera") =
        MediaItem(name.hashCode().toLong(), "/x/$folder/$name", name, folder, dur, size, date, true)

    @Test fun formatsTime() {
        assertEquals("0:00", formatTime(-5))
        assertEquals("1:05", formatTime(65_000))
        assertEquals("1:01:01", formatTime(3_661_000))
    }

    @Test fun sortsNamesNaturallyAndOthersDescending() {
        val l = listOf(v("Ep 10.mkv", 5, 1), v("ep 2.mkv", 9, 2), v("Ep 1.mkv", 7, 3))
        assertEquals(listOf("Ep 1.mkv", "ep 2.mkv", "Ep 10.mkv"), l.sortedFor(Sort.NAME).map { it.name })
        assertEquals("ep 2.mkv", l.sortedFor(Sort.SIZE).first().name)
        assertEquals("Ep 1.mkv", l.sortedFor(Sort.DATE).first().name)
    }

    @Test fun sortsVeryLongNumbersWithoutCrashing() {
        val l = listOf(v("99999999999999999999999.mp4"), v("5.mp4"))
        assertEquals("5.mp4", l.sortedFor(Sort.NAME).first().name)
    }

    @Test fun searchMatchesEveryWordInNameOrFolder() {
        val l = listOf(v("Beach trip.mp4", folder = "Goa"), v("Trip.mp4"))
        assertEquals(1, l.search("goa TRIP").size)
        assertEquals(2, l.search("  ").size)
    }

    @Test fun newOnlyWhenRecentAndUnwatched() {
        val now = 100L * 86_400
        assertTrue(isNew(now - 86_400, null, now))
        assertFalse(isNew(now - 86_400, 5_000, now))
        assertFalse(isNew(now - 8 * 86_400, null, now))
    }

    @Test fun resumesMidwayButRestartsNearEitherEnd() {
        assertEquals(50_000, resumeAt(50_000, 100_000))
        assertEquals(0, resumeAt(2_000, 100_000))
        assertEquals(0, resumeAt(97_000, 100_000))
        assertEquals(0, resumeAt(7_100_000, 7_200_000))
    }

    @Test fun seekAndLevelsClamp() {
        assertEquals(0, seekTarget(5_000, -1f, 100_000))
        assertEquals(100_000, seekTarget(95_000, 1f, 100_000))
        assertEquals(35_000, seekTarget(20_000, 1f / 6, 100_000))
        assertEquals(1f, level(0.9f, 0.5f), 0f)
        assertEquals(0f, level(0.1f, -0.5f), 0f)
    }

    @Test fun findsSidecarSubtitles() {
        val files = listOf("Movie.srt", "movie.en.ass", "Movie 2.srt", "Movie.mkv", "Other.srt")
        assertEquals(listOf("Movie.srt", "movie.en.ass"), sidecars("Movie.mkv", files))
    }

    @Test fun neverReusesAName() {
        assertEquals("a.mp4", uniqueName("a.mp4") { false })
        assertEquals("a (2).mp4", uniqueName("a.mp4") { it in setOf("a.mp4", "a (1).mp4") })
        assertEquals("a (1)", uniqueName("a") { it == "a" })
    }

    @Test fun pinDelayGrows() {
        assertEquals(0, pinDelayMs(4))
        assertEquals(30_000, pinDelayMs(5))
        assertEquals(60_000, pinDelayMs(6))
        assertEquals(3_600_000, pinDelayMs(50))
    }

    @Test fun pinHashDependsOnPinAndSalt() {
        val s = ByteArray(16) { 1 }
        assertArrayEquals(hashPin("1234", s), hashPin("1234", s))
        assertFalse(hashPin("1234", s).contentEquals(hashPin("1235", s)))
        assertFalse(hashPin("1234", s).contentEquals(hashPin("1234", ByteArray(16))))
    }

    @Test fun kidsLockNeedsCornersClockwiseFromTopLeft() {
        var p = 0
        listOf(10f to 10f, 990f to 10f, 990f to 490f, 10f to 490f).forEach { (x, y) -> p = cornerProgress(p, x, y, 1000f, 500f) }
        assertEquals(4, p)
        assertEquals(0, cornerProgress(2, 500f, 250f, 1000f, 500f))
        assertEquals(1, cornerProgress(2, 10f, 10f, 1000f, 500f))
    }

    @Test fun playlistsSurviveSavingAndBadData() {
        val p = mapOf("Songs" to listOf("/a.mp3", "/b \"x\".mp3"), "Empty" to emptyList())
        assertEquals(p, playlistsFrom(playlistsToJson(p)))
        assertEquals(emptyMap<String, List<String>>(), playlistsFrom("not json"))
    }
}
