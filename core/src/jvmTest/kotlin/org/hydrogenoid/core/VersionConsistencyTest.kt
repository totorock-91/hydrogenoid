package org.hydrogenoid.core

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Le numéro de version est écrit à trois endroits (APK, cœur, PC) : ils doivent rester égaux
 * (tools/release/set-version.sh les change ensemble), et le CHANGELOG doit avoir sa section.
 */
class VersionConsistencyTest {
    private val root = File("..").canonicalFile

    private fun find(path: String, regex: Regex): String =
        assertNotNull(regex.find(File(root, path).readText())?.groupValues?.get(1), "version introuvable dans $path")

    @Test
    fun versionIsTheSameEverywhere() {
        val android = find("androidApp/build.gradle.kts", Regex("""versionName = "([^"]+)""""))
        val desktop = find("desktopApp/build.gradle.kts", Regex("""val appVersion = "([^"]+)""""))
        assertEquals(android, HydrogenoidVersion.NAME, "core/…/Version.kt")
        assertEquals(android, desktop, "desktopApp/build.gradle.kts")
        val changelog = File(root, "CHANGELOG.md").readText()
        assertTrue(changelog.contains("## [$android]"), "CHANGELOG.md : section « ## [$android] » manquante")
        val code = find("androidApp/build.gradle.kts", Regex("""versionCode = (\d+)""")).toInt()
        assertTrue(code >= 7, "versionCode $code : ne doit jamais redescendre (0.4.0 = 7)")
    }
}
