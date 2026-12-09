package com.lumina.player

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ProDownloadTest {
    @Test fun acceptsDirectHttpAndHttpsAddressesForExplicitDownload() {
        assertNotNull(proDownloadAddress("https://example.test/video.mp4"))
        assertNotNull(proDownloadAddress("http://127.0.0.1:8765/fixture.mp4"))
        assertNotNull(proDownloadAddress("https://[2001:db8::1]/video.mp4"))
    }

    @Test fun excludesCredentialsAndNonProgressiveTransportFromPersistedJobs() {
        val rejected = listOf(
            "https://example.test/video.mp4?signature=example",
            "https://example.test/video.mp4#position",
            "https://user:password@example.test/video.mp4",
            "https://user@example.test/video.mp4",
            "rtsp://example.test/video",
            "file:///mnt/video.mp4",
            "https://example.test:65536/video.mp4",
            "https://example.test:/video.mp4",
            "https://example.test/invalid name",
            "https://example.test/" + "x".repeat(4096),
        )
        rejected.forEach { assertNull(it, proDownloadAddress(it)) }
    }
}
