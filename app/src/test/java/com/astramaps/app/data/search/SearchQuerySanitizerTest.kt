package com.astramaps.app.data.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The sanitizer is the boundary between user keystrokes and SQLite's MATCH
 * parser, so these tests probe it with exactly the input that breaks naive
 * implementations: FTS operators, quote pairs, boolean words, diacritics.
 */
class SearchQuerySanitizerTest {

    @Test
    fun `a single word becomes a prefix term`() {
        assertEquals("mauer*", SearchQuerySanitizer.sanitize("mauer"))
    }

    @Test
    fun `multiple words become an implicit AND of prefix terms`() {
        assertEquals("tempelhofer* feld*", SearchQuerySanitizer.sanitize("Tempelhofer Feld"))
    }

    @Test
    fun `extra whitespace is collapsed`() {
        assertEquals("a* b*", SearchQuerySanitizer.sanitize("  a   b  "))
    }

    @Test
    fun `fts4 operators are stripped rather than escaped`() {
        // A raw pass-through would hand MATCH `a" OR "b*` — a syntax error or
        // worse, a working boolean query the user never asked for. The OR
        // survives as an ordinary lowercase term, not an operator.
        assertEquals("a* or* b*", SearchQuerySanitizer.sanitize("a\" OR \"b*"))
    }

    @Test
    fun `a match-anything injection collapses to plain terms`() {
        assertEquals("amenity*", SearchQuerySanitizer.sanitize("amenity\" * ("))
    }

    @Test
    fun `boolean and proximity keywords lose their operator casing`() {
        // FTS4 reads uppercase NEAR/OR/AND as operators; the fold to lowercase
        // turns them into ordinary terms.
        assertEquals("near* or* and*", SearchQuerySanitizer.sanitize("NEAR OR AND"))
    }

    @Test
    fun `hyphenated input splits into terms`() {
        assertEquals("bike* parking*", SearchQuerySanitizer.sanitize("Bike-parking"))
    }

    @Test
    fun `diacritics fold so ascii typing matches accented names`() {
        assertEquals("kopenick*", SearchQuerySanitizer.sanitize("Köpenick"))
    }

    @Test
    fun `digits are kept`() {
        assertEquals("bahnhof* 42*", SearchQuerySanitizer.sanitize("Bahnhof 42"))
    }

    @Test
    fun `punctuation only input yields null`() {
        assertNull(SearchQuerySanitizer.sanitize("\" * ( ) -"))
    }

    @Test
    fun `empty and blank input yield null`() {
        assertNull(SearchQuerySanitizer.sanitize(""))
        assertNull(SearchQuerySanitizer.sanitize("   "))
    }
}
