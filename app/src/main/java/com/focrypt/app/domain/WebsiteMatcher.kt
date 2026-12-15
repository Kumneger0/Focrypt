package com.focrypt.app.domain

import java.util.Locale

object WebsiteMatcher {

    val KNOWN_BROWSER_URL_BAR_IDS: Map<String, List<String>> = mapOf(
        "com.android.chrome" to listOf("com.android.chrome:id/url_bar"),
        "com.chrome.beta" to listOf("com.chrome.beta:id/url_bar"),
        "com.chrome.dev" to listOf("com.chrome.dev:id/url_bar"),
        "com.sec.android.app.sbrowser" to listOf(
            "com.sec.android.app.sbrowser:id/location_bar_edit_text",
            "com.sec.android.app.sbrowser:id/url_bar",
        ),
        "com.sec.android.app.sbrowser.beta" to listOf(
            "com.sec.android.app.sbrowser.beta:id/location_bar_edit_text",
        ),
        "org.mozilla.firefox" to listOf(
            "org.mozilla.firefox:id/mozac_browser_toolbar_url_view",
            "org.mozilla.firefox:id/url_bar_title",
        ),
        "org.mozilla.firefox_beta" to listOf(
            "org.mozilla.firefox_beta:id/mozac_browser_toolbar_url_view",
        ),
        "org.mozilla.fenix" to listOf(
            "org.mozilla.fenix:id/mozac_browser_toolbar_url_view",
        ),
        "com.brave.browser" to listOf("com.brave.browser:id/url_bar"),
        "com.microsoft.emmx" to listOf("com.microsoft.emmx:id/url_bar"),
        "com.opera.browser" to listOf("com.opera.browser:id/url_field"),
        "com.opera.mini.native" to listOf("com.opera.mini.native:id/url_field"),
        "com.duckduckgo.mobile.android" to listOf("com.duckduckgo.mobile.android:id/omnibarTextInput"),
        "com.vivaldi.browser" to listOf("com.vivaldi.browser:id/url_bar"),
        "com.kiwibrowser.browser" to listOf("com.kiwibrowser.browser:id/url_bar"),
        "com.UCMobile.intl" to listOf("com.UCMobile.intl:id/url_edittext"),
    )

    val KNOWN_BROWSER_PACKAGES: Set<String>
        get() = KNOWN_BROWSER_URL_BAR_IDS.keys

    fun normalizeEntry(raw: String): String? {
        var cleaned = raw.trim().lowercase(Locale.ROOT)
        if (cleaned.isEmpty() || cleaned.any { it.isWhitespace() }) {
            return null
        }
        cleaned = stripSchemeAndWww(cleaned)
        val slashIndex = cleaned.indexOf('/')
        val host = if (slashIndex >= 0) cleaned.substring(0, slashIndex) else cleaned
        val path = if (slashIndex >= 0) cleaned.substring(slashIndex) else ""

        val cleanHost = host.substringBefore(':').trimEnd('.')
        if (cleanHost.length < 3 || '.' !in cleanHost) {
            return null
        }
        if (cleanHost.startsWith('.') || ".." in cleanHost) {
            return null
        }
        val cleanPath = path.trimEnd('/')
        return if (cleanPath.isEmpty()) cleanHost else cleanHost + cleanPath
    }

    fun parseEntries(rawText: String): Set<String> {
        if (rawText.isBlank()) return emptySet()
        return rawText
            .split(',', '\n', '\r', ';', ' ', '\t')
            .mapNotNullTo(LinkedHashSet()) { normalizeEntry(it) }
            .toSet()
    }

    fun matchesRule(rawUrlText: String, normalizedRule: String): Boolean {
        val candidate = rawUrlText.trim().lowercase(Locale.ROOT)
        if (candidate.isEmpty() || candidate.any { it.isWhitespace() } || '.' !in candidate) {
            return false
        }
        val withoutScheme = stripSchemeAndWww(candidate)
        val urlSlash = withoutScheme.indexOf('/')
        val urlHostPort = if (urlSlash >= 0) withoutScheme.substring(0, urlSlash) else withoutScheme
        val urlHost = urlHostPort.substringBefore(':').substringBefore('?').substringBefore('#')
        if (urlHost.isEmpty() || '.' !in urlHost) {
            return false
        }
        val urlPath = if (urlSlash >= 0) withoutScheme.substring(urlSlash) else ""

        val ruleSlash = normalizedRule.indexOf('/')
        val ruleHost = if (ruleSlash >= 0) normalizedRule.substring(0, ruleSlash) else normalizedRule
        val rulePath = if (ruleSlash >= 0) normalizedRule.substring(ruleSlash) else ""

        val hostMatches = urlHost == ruleHost || urlHost.endsWith(".$ruleHost")
        if (!hostMatches) {
            return false
        }
        if (rulePath.isEmpty()) {
            return true
        }
        return urlPath == rulePath ||
            urlPath.startsWith("$rulePath/") ||
            urlPath.startsWith("$rulePath?") ||
            urlPath.startsWith("$rulePath#") ||
            urlPath.startsWith(rulePath)
    }

    fun findMatchingWebsite(rawUrlText: String?, blockedWebsites: Set<String>): String? {
        if (rawUrlText.isNullOrBlank() || blockedWebsites.isEmpty()) {
            return null
        }
        for (rule in blockedWebsites) {
            if (matchesRule(rawUrlText, rule)) {
                return rule
            }
        }
        return null
    }

    private fun stripSchemeAndWww(value: String): String {
        var result = value
        if (result.startsWith("https://")) {
            result = result.removePrefix("https://")
        } else if (result.startsWith("http://")) {
            result = result.removePrefix("http://")
        }
        if (result.startsWith("www.")) {
            result = result.removePrefix("www.")
        }
        return result
    }
}
