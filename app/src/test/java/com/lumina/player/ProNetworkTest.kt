package com.lumina.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProNetworkTest {
    @Test fun validatesSupportedHttpSourcesWithoutReadingUriOnAndroid() {
        val accepted = listOf(
            "https://cdn.example/movie.mp4",
            "HTTP://127.0.0.1:8765/fixture.mp4",
            "https://[2001:db8::1]/live.m3u8",
            "rtsp://127.0.0.1:8554/stream",
            "https://site.example/video?signature=sample",
        )
        for (url in accepted) assertNotNull(url, proNetworkParse(url))
        val rejected = listOf(
            "https://user:secret@site.example/file",
            "rtsp://user:secret@site.example/file",
            "rtsp://site.example:0/stream",
            "file:///tmp/a.mp4",
            "https:site.example",
            "https://site.example:/",
            "http://site.example:65536/",
            "https://site.example/broken path",
            "https://site.example/bad\\path",
            "https://site.example/i\nj",
            "javascript:alert(1)",
            "https://site.example/" + "a".repeat(4096),
        )
        for (url in rejected) assertNull(url, proNetworkParse(url))
    }

    @Test fun excludesSensitiveOrCleartextLinksFromPersistence() {
        assertTrue(proNetworkParse("https://site.example/video.mp4")!!.rememberable)
        assertFalse(proNetworkParse("http://site.example/video.mp4")!!.rememberable)
        assertFalse(proNetworkParse("rtsp://site.example/stream")!!.rememberable)
        assertFalse(proNetworkParse("https://site.example/video.mp4?auth=sample")!!.rememberable)
        assertFalse(proNetworkParse("https://site.example/video.mp4#sample")!!.rememberable)
    }

    @Test fun boundsTransientRetriesAndLeavesAuthFailuresManual() {
        assertEquals(1000L, proNetworkRetryDelay(503, true, 1, true))
        assertEquals(2000L, proNetworkRetryDelay(408, true, 2, true))
        assertEquals(4000L, proNetworkRetryDelay(null, true, 3, true))
        assertNull(proNetworkRetryDelay(503, true, 4, true))
        assertNull(proNetworkRetryDelay(401, true, 1, true))
        assertNull(proNetworkRetryDelay(403, true, 1, true))
        assertNull(proNetworkRetryDelay(429, true, 1, true))
        assertNull(proNetworkRetryDelay(null, false, 1, true))
        assertNull(proNetworkRetryDelay(503, true, 1, false))
    }

    @Test fun startupTargetsFitTheirBufferProfiles() {
        assertEquals(listOf(2000, 5000, 10000),
            listOf(ProNetworkBuffer.LOW, ProNetworkBuffer.MEDIUM, ProNetworkBuffer.HIGH).map { it.start })
        for (buffer in ProNetworkBuffer.values()) {
            assertTrue(buffer.start <= buffer.min)
            assertTrue(buffer.rebuffer <= buffer.min)
            assertTrue(buffer.min <= buffer.max)
        }
    }
}
