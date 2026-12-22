package dev.kagami.telemetry.collector

import java.util.Locale

internal object BrowserCatalog {
    private val BROWSER_PACKAGES: Set<String> = setOf(
        "com.android.chrome",
        "com.chrome.beta",
        "com.chrome.dev",
        "com.chrome.canary",
        "org.mozilla.firefox",
        "org.mozilla.firefox_beta",
        "org.mozilla.fenix",
        "org.mozilla.focus",
        "com.brave.browser",
        "com.opera.browser",
        "com.opera.gx",
        "com.opera.mini.native",
        "com.opera.touch",
        "com.microsoft.emmx",
        "com.yandex.browser",
        "com.yandex.browser.beta",
        "com.yandex.browser.alpha",
        "com.vivaldi.browser",
        "com.kiwibrowser.browser",
        "org.cromite.cromite",
        "com.duckduckgo.mobile.android",
        "com.sec.android.app.sbrowser",
        "mark.via.gp",
        "mark.via",
        "com.heytap.browser",
        "com.coloros.browser",
        "com.oplus.browser",
        "com.mi.globalbrowser",
        "com.android.browser",
        "com.ucmobile.intl",
        "org.torproject.torbrowser",
        "com.aloha.browser",
        "com.mycompany.app.soulbrowser",
        "com.ecosia.android",
        "com.arc.android"
    )

    private val families = setOf("chrome", "firefox", "fenix", "opera", "vivaldi",
        "brave", "cromite", "duckduckgo", "webview")

    fun matches(pkgName: String?, label: String? = null): Boolean {
        val pkg = pkgName.orEmpty().trim().lowercase(Locale.ROOT)
        if (pkg.isBlank()) return false
        if (pkg in BROWSER_PACKAGES) return true
        if (pkg.split('.').any { it in families || it.endsWith("browser") }) return true
        val name = label.orEmpty().trim().lowercase(Locale.ROOT)
        return name.contains("браузер") || name.contains("browser")
    }
}
