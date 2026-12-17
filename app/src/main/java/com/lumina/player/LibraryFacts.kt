package com.lumina.player

import java.util.Locale

internal enum class LibraryFacet(val label: String, vararg val choices: String) {
    Length("Duration", "Any", "Under 1 min", "1–5 min", "5–20 min", "20–60 min", "1 hour+", "Unknown"),
    Quality("Resolution", "Any", "Below HD", "HD", "Full HD", "QHD", "4K+", "Unknown"),
    Shape("Orientation", "Any", "Landscape", "Portrait", "Square", "Unknown"),
    Weight("File size", "Any", "Under 25 MB", "25–100 MB", "100–500 MB", "500 MB–1 GB", "1 GB+", "Unknown"),
    Format("Format", "Any", "MP4", "MKV", "WebM", "MOV", "AVI", "TS / MTS", "3GP", "Other"),
    Changed("Modified", "Any", "Last 24 hours", "Last 7 days", "Last 30 days", "Older than 30 days", "Unknown"),
    Search("Search in", "Title & folder", "File title", "Folder path");
}

internal data class LibraryFacts(
    val name: String, val path: String, val duration: Long, val bytes: Long,
    val width: Int, val height: Int, val modified: Long,
) {
    val extension get() = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
    val resolution get() = minOf(width, height)
    private fun bucket(value: Long, vararg boundaries: Long): Int =
        if (value <= 0) boundaries.size + 2 else boundaries.indexOfFirst { value < it }.let { if (it < 0) boundaries.size + 1 else it + 1 }

    fun matches(facet: LibraryFacet, index: Int, nowSeconds: Long, terms: List<String>): Boolean {
        if (facet == LibraryFacet.Search) {
            val haystack = when (index) { 1 -> name; 2 -> path; else -> "$name $path" }
            return terms.all { haystack.contains(it, ignoreCase = true) }
        }
        if (index == 0) return true
        val actual = when (facet) {
            LibraryFacet.Length -> bucket(duration, 60_000L, 300_000L, 1_200_000L, 3_600_000L)
            LibraryFacet.Quality -> bucket(resolution.toLong(), 720L, 1080L, 1440L, 2160L)
            LibraryFacet.Shape -> when {
                width <= 0 || height <= 0 -> 4
                width == height -> 3
                width > height -> 1
                else -> 2
            }
            LibraryFacet.Weight -> bucket(bytes, 25_000_000L, 100_000_000L, 500_000_000L, 1_000_000_000L)
            LibraryFacet.Format -> when (extension) {
                "mp4", "m4v" -> 1
                "mkv" -> 2
                "webm" -> 3
                "mov" -> 4
                "avi" -> 5
                "ts", "mts", "m2ts" -> 6
                "3gp", "3g2" -> 7
                else -> 8
            }
            LibraryFacet.Changed -> {
                val age = (nowSeconds - modified).coerceAtLeast(0)
                return modified > 0 && when (index) {
                    1 -> age < 86_400
                    2 -> age < 604_800
                    3 -> age < 2_592_000
                    4 -> age >= 2_592_000
                    else -> false
                } || modified <= 0 && index == 5
            }
            LibraryFacet.Search -> return true
        }
        return actual == index
    }
}

internal fun libraryFolderId(volume: String?, path: String?, bucket: String?): String {
    val key = path?.trim('/')?.takeIf { it.isNotBlank() } ?: bucket?.trim()?.takeIf { it.isNotBlank() } ?: ""
    return "${volume.orEmpty()}:${key}"
}
