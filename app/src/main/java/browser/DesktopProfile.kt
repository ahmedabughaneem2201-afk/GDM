package com.abdallahaler.admglass.browser

import android.webkit.WebSettings
import android.webkit.WebView
import androidx.webkit.ScriptHandler
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

internal fun desktopAgent(original: String): String {
    val version = Regex("""Chrome/([0-9.]+)""").find(original)?.groupValues?.get(1) ?: "120.0.0.0"
    return "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$version Safari/537.36"
}

/** A different profile for each WebView. Switching one tab cannot change a sibling. */
internal class DesktopProfile(private val web: WebView, private val script: String) {
    private val original = WebSettings.getDefaultUserAgent(web.context)
    private val hints = if (WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA))
        runCatching { WebSettingsCompat.getUserAgentMetadata(web.settings) }.getOrNull() else null
    private var start: ScriptHandler? = null
    private var enabled = false

    fun apply(desktop: Boolean) {
        if (desktop == enabled) return
        enabled = desktop
        start?.remove()
        start = null
        if (desktop && WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            start = runCatching { WebViewCompat.addDocumentStartJavaScript(web, script, setOf("*")) }.getOrNull()
        }
        web.settings.apply {
            useWideViewPort = true
            loadWithOverviewMode = true
            setSupportZoom(true)
            userAgentString = if (desktop) desktopAgent(original) else null
        }
        hints?.let { originalHints -> runCatching {
            val next = if (!desktop) originalHints else androidx.webkit.UserAgentMetadata.Builder(originalHints)
                .setMobile(false).setPlatform("Linux").setPlatformVersion("6.0.0")
                .setModel("").setArchitecture("x86").setBitness(64).build()
            WebSettingsCompat.setUserAgentMetadata(web.settings, next)
        } }
        web.setInitialScale(0)
    }

    fun commit() {
        if (enabled) web.evaluateJavascript(script, null)
    }
}
