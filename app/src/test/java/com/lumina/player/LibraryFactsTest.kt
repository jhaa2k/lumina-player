package com.lumina.player

import org.junit.Assert.*
import org.junit.Test

class LibraryFactsTest {
    private val now = 5_000_000L
    private val movie = LibraryFacts("Holiday.MKV", "Movies/Trips", 300_000L, 100_000_000L, 1920, 1080, now - 3 * 86_400L)
    private fun LibraryFacts.has(facet: LibraryFacet, choice: Int, vararg terms: String) =
        matches(facet, choice, now, terms.toList())

    @Test fun durationBoundaryBelongsToNextRange() {
        assertFalse(movie.has(LibraryFacet.Length, 2))
        assertTrue(movie.has(LibraryFacet.Length, 3))
        assertTrue(movie.copy(duration = 0).has(LibraryFacet.Length, 6))
    }

    @Test fun usesShortEdgeAndOrientation() {
        val portrait = movie.copy(width = 1080, height = 1920)
        assertTrue(portrait.has(LibraryFacet.Quality, 3))
        assertTrue(portrait.has(LibraryFacet.Shape, 2))
        assertFalse(portrait.has(LibraryFacet.Shape, 1))
        assertTrue(movie.copy(width = 0, height = 0).has(LibraryFacet.Quality, 6))
    }

    @Test fun extensionIsCaseInsensitiveAndFileSizeRangesDoNotOverlap() {
        assertTrue(movie.has(LibraryFacet.Format, 2))
        assertFalse(movie.has(LibraryFacet.Format, 1))
        assertFalse(movie.has(LibraryFacet.Weight, 2))
        assertTrue(movie.has(LibraryFacet.Weight, 3))
    }

    @Test fun recentWindowsAndUnknownTimestamps() {
        assertFalse(movie.has(LibraryFacet.Changed, 1))
        assertTrue(movie.has(LibraryFacet.Changed, 2))
        assertTrue(movie.has(LibraryFacet.Changed, 3))
        assertFalse(movie.has(LibraryFacet.Changed, 4))
        assertTrue(movie.copy(modified = 0).has(LibraryFacet.Changed, 5))
    }

    @Test fun searchScopesRequireEveryTerm() {
        assertTrue(movie.has(LibraryFacet.Search, 0, "holiday", "trips"))
        assertFalse(movie.has(LibraryFacet.Search, 1, "trips"))
        assertTrue(movie.has(LibraryFacet.Search, 2, "trips"))
        assertFalse(movie.has(LibraryFacet.Search, 2, "trips", "holiday"))
    }

    @Test fun sameNamedFoldersDoNotMergeAcrossParentsOrVolumes() {
        assertEquals(libraryFolderId("primary", "Movies/Trips/", "Trips"), libraryFolderId("primary", "Movies/Trips", "Trips"))
        assertNotEquals(libraryFolderId("primary", "Movies/Trips", "Trips"), libraryFolderId("primary", "Downloads/Trips", "Trips"))
        assertNotEquals(libraryFolderId("primary", "Movies/Trips", "Trips"), libraryFolderId("card", "Movies/Trips", "Trips"))
    }
}
