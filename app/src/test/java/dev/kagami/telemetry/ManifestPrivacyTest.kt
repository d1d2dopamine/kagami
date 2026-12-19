package dev.kagami.telemetry

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class ManifestPrivacyTest {

    private fun locateManifestFile(): File {
        val candidates = listOf(
            File("src/main/AndroidManifest.xml"),
            File("app/src/main/AndroidManifest.xml")
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("Could not locate AndroidManifest.xml from working directory: ${File(".").absolutePath}")
    }

    private fun readPermissionsAndServices(manifestFile: File): Pair<Set<String>, String> {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            isIgnoringComments = true
        }
        val doc = factory.newDocumentBuilder().parse(manifestFile)

        val permissions = linkedSetOf<String>()
        val permNodes = doc.getElementsByTagName("uses-permission")
        for (i in 0 until permNodes.length) {
            val el = permNodes.item(i) as? Element ?: continue
            val name = el.getAttributeNS(ANDROID_NS, "name").ifBlank { el.getAttribute("android:name") }
            if (name.isNotBlank()) permissions += name
        }
        val sdk23Nodes = doc.getElementsByTagName("uses-permission-sdk-23")
        for (i in 0 until sdk23Nodes.length) {
            val el = sdk23Nodes.item(i) as? Element ?: continue
            val name = el.getAttributeNS(ANDROID_NS, "name").ifBlank { el.getAttribute("android:name") }
            if (name.isNotBlank()) permissions += name
        }

        val rawWithoutComments = manifestFile.readText(Charsets.UTF_8)
            .replace(Regex("<!--.*?-->", setOf(RegexOption.DOT_MATCHES_ALL)), "")

        return permissions to rawWithoutComments
    }

    @Test
    fun manifest_internetIsGuardedByStrictLanOnlyNetworkSecurityConfig() {
        val manifestFile = locateManifestFile()
        assertNotNull(manifestFile)
        val (_, xmlWithoutComments) = readPermissionsAndServices(manifestFile)

        // INTERNET is permitted solely for local RFC1918 LAN sync and must be paired
        // with our strict network_security_config.xml (no cleartext, no public CA anchors).
        assert(xmlWithoutComments.contains("android:networkSecurityConfig=\"@xml/network_security_config\"")) {
            "android:networkSecurityConfig=\"@xml/network_security_config\" must be declared on <application>"
        }

        val nscCandidates = listOf(
            File("src/main/res/xml/network_security_config.xml"),
            File("app/src/main/res/xml/network_security_config.xml")
        )
        val nscFile = nscCandidates.firstOrNull { it.isFile }
            ?: error("Could not locate network_security_config.xml")
        val nscText = nscFile.readText(Charsets.UTF_8)
            .replace(Regex("<!--.*?-->", setOf(RegexOption.DOT_MATCHES_ALL)), "")

        assert(nscText.contains("cleartextTrafficPermitted=\"false\"")) {
            "network_security_config.xml must set cleartextTrafficPermitted=\"false\""
        }
        val baseConfig = Regex("<base-config[^>]*>(.*?)</base-config>", setOf(RegexOption.DOT_MATCHES_ALL))
            .find(nscText)?.groupValues?.getOrNull(1)
            ?: error("network_security_config.xml must declare <base-config>")
        assertFalse(
            "<base-config> must NOT trust system public CAs by default",
            baseConfig.contains("src=\"system\"")
        )
        val allowedHosts = setOf(
            "api.github.com",
            "github.com",
            "objects.githubusercontent.com",
            "release-assets.githubusercontent.com"
        )
        val domains = Regex("<domain[^>]*>([^<]+)</domain>")
            .findAll(nscText)
            .map { it.groupValues[1].trim().lowercase() }
            .toList()
        assertTrue(
            "Only GitHub Releases domains may be allowlisted in network_security_config.xml; found $domains",
            domains.all { it in allowedHosts }
        )
    }

    @Test
    fun manifest_hasNoForegroundServiceOrDataSync() {
        val manifestFile = locateManifestFile()
        val (permissions, xmlWithoutComments) = readPermissionsAndServices(manifestFile)

        assertFalse(
            "FOREGROUND_SERVICE permission must NOT be present",
            permissions.any { it.contains("FOREGROUND_SERVICE") }
        )
        assertFalse(
            "FOREGROUND_SERVICE must NOT appear in active manifest XML",
            xmlWithoutComments.contains("FOREGROUND_SERVICE")
        )
        assertFalse(
            "dataSync foregroundServiceType must NOT appear in active manifest XML",
            xmlWithoutComments.contains("dataSync")
        )
    }

    @Test
    fun manifest_hasNoPreciseOrBackgroundLocationOrAccessibilityService() {
        val manifestFile = locateManifestFile()
        val (permissions, xmlWithoutComments) = readPermissionsAndServices(manifestFile)

        assertFalse(
            "ACCESS_FINE_LOCATION must NOT be present",
            "android.permission.ACCESS_FINE_LOCATION" in permissions
        )
        assertFalse(
            "ACCESS_BACKGROUND_LOCATION must NOT be present",
            "android.permission.ACCESS_BACKGROUND_LOCATION" in permissions
        )
        assertFalse(
            "ACCESS_FINE_LOCATION must NOT appear in active manifest XML",
            xmlWithoutComments.contains("ACCESS_FINE_LOCATION")
        )
        assertFalse(
            "ACCESS_BACKGROUND_LOCATION must NOT appear in active manifest XML",
            xmlWithoutComments.contains("ACCESS_BACKGROUND_LOCATION")
        )
        assertFalse(
            "AccessibilityService must NOT appear in active manifest XML",
            xmlWithoutComments.contains("AccessibilityService")
        )
    }

    @Test
    fun manifest_notificationListenerServiceIsProtectedBySystemBindPermission() {
        val manifestFile = locateManifestFile()
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            isIgnoringComments = true
        }
        val doc = factory.newDocumentBuilder().parse(manifestFile)

        val services = doc.getElementsByTagName("service")
        var listenerService: Element? = null
        for (i in 0 until services.length) {
            val el = services.item(i) as? Element ?: continue
            val name = el.getAttributeNS(ANDROID_NS, "name").ifBlank { el.getAttribute("android:name") }
            if (name == ".collector.KagamiNotificationListenerService" ||
                name == "dev.kagami.telemetry.collector.KagamiNotificationListenerService"
            ) {
                listenerService = el
                break
            }
        }

        assertNotNull(
            "KagamiNotificationListenerService must be declared in AndroidManifest.xml",
            listenerService
        )
        val permission = listenerService!!.getAttributeNS(ANDROID_NS, "permission")
            .ifBlank { listenerService.getAttribute("android:permission") }
        assertEquals(
            "android.permission.BIND_NOTIFICATION_LISTENER_SERVICE",
            permission
        )

        val actions = listenerService.getElementsByTagName("action")
        var hasNotificationListenerAction = false
        for (i in 0 until actions.length) {
            val actionEl = actions.item(i) as? Element ?: continue
            val actionName = actionEl.getAttributeNS(ANDROID_NS, "name")
                .ifBlank { actionEl.getAttribute("android:name") }
            if (actionName == "android.service.notification.NotificationListenerService") {
                hasNotificationListenerAction = true
                break
            }
        }
        assertTrue(
            "KagamiNotificationListenerService must declare NotificationListenerService intent-filter action",
            hasNotificationListenerAction
        )
    }

    companion object {
        private const val ANDROID_NS = "http://schemas.android.com/apk/res/android"
    }
}
