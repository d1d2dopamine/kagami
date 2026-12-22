package dev.kagami.telemetry

import dev.kagami.telemetry.collector.*
import dev.kagami.telemetry.data.db.SyncStateEntity
import dev.kagami.telemetry.ui.health.collectionLabel
import org.junit.Assert.*
import org.junit.Test

class FreshnessTest {
    @Test fun browsersStayBrowsersAcrossClassifiers() {
        for (pkg in listOf("com.brave.browser", "com.brave.browser_beta", "com.brave.browser_nightly",
            "com.UCMobile.intl", "org.mozilla.focus", "org.signal.browser")) {
            assertEquals(pkg, AppCategory.BROWSER, AppCategoryClassifier.classify(pkg, androidCategory = 4))
            assertTrue(pkg, MediaContentClassifier.isBrowserPackage(pkg))
            assertFalse(pkg, MediaNoiseFilter.isMessengerPackage(pkg))
        }
        assertEquals(AppCategory.MESSENGER, AppCategoryClassifier.classify("com.Slack"))
        assertEquals(AppCategory.TOOLS, AppCategoryClassifier.classify("com.openai.chatgpt"))
        assertFalse(MediaContentClassifier.isBrowserPackage("org.tools.operation"))
    }

    @Test fun filmTitleDoesNotHideBrowserPlayback() {
        assertFalse(MediaNoiseFilter.isNonMusicVoiceOrCall("com.brave.browser", "Кино", "Звонок"))
        assertTrue(MediaNoiseFilter.isNonMusicVoiceOrCall("org.telegram.messenger", null, "Входящий звонок"))
    }

    @Test fun missingFailedAndOldChecksAreDifferent() {
        val row = SyncStateEntity(source = "usage_events", lastRunTsMs = 1000L, lastRunStatus = "ok")
        assertFalse(collectionLabel(row, 2000L).contains("Давно"))
        assertTrue(collectionLabel(row, 3601000L).startsWith("Давно"))
        assertTrue(collectionLabel(row.copy(lastRunStatus = "error"), 3601000L).startsWith("Ошибка"))
        assertEquals("Нет доступа", collectionLabel(row.copy(lastRunStatus = "no_permission"), 2000L))
        assertEquals("Ещё не проверяли", collectionLabel(null, 2000L))
    }
}
