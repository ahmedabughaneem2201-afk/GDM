package com.abdallahaler.admglass.browser

import java.util.Locale

/** Immutable, local snapshot. Rules never match a query token or the substring of a domain. */
internal class BrowserShield private constructor(private val rules: Array<String>) {
    val size get() = rules.size
    companion object {
        fun normalize(host: String?) = host.orEmpty().trimEnd('.').lowercase(Locale.ROOT)
        // Boundary-aware subset of BlockAds adPathPatterns, plus standard creative endpoints.
        private val adPath = Regex("""(?:^|/)(?:pagead2?|adserver|popunder|popads|doubleclick|inpagepush|adsbygoogle|advertisement|adservice|adclick|adframe|adscript|ads\.js|adsbygoogle\.js|prebid\.js|gampad/ads|vast/ads)(?:[./_-]|$)""")
        private val slots = Regex("""(?:^|/)(?:ads|adverts)/(?:banner|serve|display|show|popup|click|request|render|pixel|ad)(?:[./_-]|$)""")
        fun parse(lines: Sequence<String>): BrowserShield {
            val sorted = lines.map { normalize(it.trim()) }
                .filter { it.contains('.') && !it.startsWith('#') &&
                    it.all { c -> c in 'a'..'z' || c in '0'..'9' || c == '.' || c == '-' } }
                .toList().toTypedArray()
            sorted.sort()
            return BrowserShield(sorted)
        }
    }

    fun block(page: String?, resource: String?, mainFrame: Boolean, enabled: Boolean, path: String = ""): Boolean {
        if (!enabled) return false
        val owner = normalize(page)
        var domain = normalize(resource)
        if (domain.isEmpty() || domain.length > 253) return false
        val clean = path.substringBefore('?').substringBefore('#').lowercase(Locale.ROOT)
        if (adPath.containsMatchIn(clean) || slots.containsMatchIn(clean)) return true
        if (owner == domain && !mainFrame) return false
        while ('.' in domain) {
            if (rules.binarySearch(domain) >= 0) return true
            domain = domain.substringAfter('.')
        }
        return false
    }
}
