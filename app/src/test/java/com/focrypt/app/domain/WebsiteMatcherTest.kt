package com.focrypt.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebsiteMatcherTest {

    @Test
    fun normalizeAndParseEntriesHandleSchemesWwwPathsAndInvalidInputs() {
        assertEquals("youtube.com", WebsiteMatcher.normalizeEntry("https://www.YouTube.com/"))
        assertEquals("youtube.com/shorts", WebsiteMatcher.normalizeEntry("http://youtube.com/shorts/"))
        assertEquals("old.reddit.com", WebsiteMatcher.normalizeEntry("old.reddit.com"))
        assertNull(WebsiteMatcher.normalizeEntry(""))
        assertNull(WebsiteMatcher.normalizeEntry("not a domain"))
        assertNull(WebsiteMatcher.normalizeEntry("localhost"))

        val parsed = WebsiteMatcher.parseEntries("https://www.youtube.com, reddit.com\nx.com; bad input")
        assertEquals(setOf("youtube.com", "reddit.com", "x.com"), parsed)
    }

    @Test
    fun matchesExactDomainsSubdomainsAndPathsWithoutFalsePositives() {
        assertTrue(WebsiteMatcher.matchesRule("youtube.com", "youtube.com"))
        assertTrue(WebsiteMatcher.matchesRule("https://m.youtube.com/watch?v=123", "youtube.com"))
        assertTrue(WebsiteMatcher.matchesRule("www.youtube.com", "youtube.com"))
        assertFalse(WebsiteMatcher.matchesRule("notyoutube.com", "youtube.com"))
        assertFalse(WebsiteMatcher.matchesRule("google.com/search?q=youtube.com", "youtube.com"))
        assertFalse(WebsiteMatcher.matchesRule("youtube.com watch shorts", "youtube.com"))

        // Path rule
        assertTrue(WebsiteMatcher.matchesRule("https://www.youtube.com/shorts/abc", "youtube.com/shorts"))
        assertFalse(WebsiteMatcher.matchesRule("https://www.youtube.com/watch?v=abc", "youtube.com/shorts"))

        assertEquals(
            "reddit.com",
            WebsiteMatcher.findMatchingWebsite("https://old.reddit.com/r/android", setOf("x.com", "reddit.com")),
        )
        assertNull(
            WebsiteMatcher.findMatchingWebsite("https://wikipedia.org", setOf("x.com", "reddit.com")),
        )
    }
}
