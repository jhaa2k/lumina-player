package com.lumina.player

import org.junit.Assert.*
import org.junit.Test

class ProWebDavTest {
    @Test fun requiresCleanHttpsFolderAddress() {
        assertEquals("https://example.test/dav/videos/", proWebDavRoot("https://example.test/dav/videos").toString())
        listOf(
            "http://example.test/dav/",
            "https://user:pw@example.test/dav/",
            "https://@example.test/dav/",
            "https://example.test/dav/?token=value",
            "https://example.test/dav/#private",
            "https://example.test/dav%2Fother/",
            "https://example.test/dav%252fother/",
        ).forEach { assertNull(proWebDavRoot(it)) }
    }

    @Test fun onlyDirectChildrenAtTheAuthorizedOriginAreListed() {
        val folder = proWebDavRoot("https://example.test/dav/videos/")!!
        assertEquals("https://example.test/dav/videos/New%20video.mp4",
            proWebDavChild(folder, "/dav/videos/New%20video.mp4").toString())
        assertNotNull(proWebDavChild(folder, "subfolder/"))
        listOf(
            "..", "../secret.mp4", "/dav/videos/", "/dav/videos/other/almost.mp4",
            "/dav/videos2/video.mp4", "/dav/videos/another%2fescape.mp4",
            "/dav/videos/%252e%252e", "/dav/videos/video.mp4?token=abc",
            "https://other.test/dav/videos/video.mp4", "//other.test/dav/videos/video.mp4",
            "https://example.test:444/dav/videos/video.mp4", "http://example.test/dav/videos/video.mp4",
        ).forEach { assertNull("unexpected WebDAV child: $it", proWebDavChild(folder, it)) }
    }
}
