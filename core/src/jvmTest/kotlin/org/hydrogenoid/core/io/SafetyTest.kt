package org.hydrogenoid.core.io

import org.hydrogenoid.core.app.SafeNames
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Noms et archives venus de l'extérieur (kits téléchargés, chansons partagées). */
class SafetyTest {
    private lateinit var root: File

    @BeforeTest
    fun setUp() {
        root = Files.createTempDirectory("h2safety").toFile()
    }

    @AfterTest
    fun tearDown() {
        root.deleteRecursively()
    }

    @Test
    fun dangerousNamesBecomeHarmless() {
        assertEquals("kit", SafeNames.fileName("..", "kit"))
        assertEquals("kit", SafeNames.fileName(" . ", "kit"))
        assertEquals("kit", SafeNames.fileName("", "kit"))
        assertEquals("cache", SafeNames.fileName(".cache", "kit"))
        assertEquals("_.._etc", SafeNames.fileName("/../etc", "kit"))
        assertEquals("_CON", SafeNames.fileName("CON", "kit"))
        assertEquals("_nul.wav", SafeNames.fileName("nul.wav", "kit"))
        assertEquals(120, SafeNames.fileName("x".repeat(500), "kit").length)
        assertEquals("GMRockKit", SafeNames.fileName("GMRockKit", "kit"))
        assertEquals("Boss DR-110", SafeNames.fileName(" Boss DR-110 ", "kit"))
        // Jamais un séparateur ni un nom désignant un dossier existant.
        for (n in listOf("..", ".", "a/b", "a\\b", "../..", "C:\\x", " .. ")) {
            val s = SafeNames.fileName(n, "kit")
            assertTrue('/' !in s && '\\' !in s && s != "." && s != "..", "« $n » → « $s »")
        }
    }

    private fun zip(entries: Map<String, ByteArray>): ByteArray {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { z ->
            for ((name, data) in entries) {
                z.putNextEntry(ZipEntry(name))
                z.write(data)
                z.closeEntry()
            }
        }
        return bytes.toByteArray()
    }

    @Test
    fun aKitNamedDotDotCannotWipeTheAppData() {
        // Données de l'appli à côté du dossier des kits : elles doivent survivre.
        val kits = File(root, "drumkits").apply { mkdirs() }
        val songs = File(root, "songs").apply { mkdirs() }
        File(songs, "ma-chanson.h2song").writeText("précieux")
        File(kits, "Mon kit").apply { mkdirs() }.resolve("drumkit.xml").writeText("<drumkit_info/>")
        val xml = File("src/jvmTest/resources/hydrogen-tests/kits/kit-1.2.3/drumkit.xml").readText()
            .replaceFirst("<name>Legacy-1.2.3</name>", "<name>..</name>")
        val archive = File(root, "piege.zip").apply { writeBytes(zip(mapOf("piege/drumkit.xml" to xml.toByteArray()))) }
        val info = FileKitRepository(kits).install(LocalFileSource(archive))
        assertEquals("précieux", File(songs, "ma-chanson.h2song").readText())
        assertTrue(File(kits, "Mon kit/drumkit.xml").isFile, "les autres kits sont intacts")
        assertEquals(File(kits, "kit").canonicalPath, File(info.directory).canonicalPath)
    }

    @Test
    fun oversizedArchivesAreRefused() {
        val many = zip((1..30).associate { "kit/f$it.wav" to ByteArray(10) })
        assertFailsWith<IllegalArgumentException> {
            KitArchives.extract(ByteArrayInputStream(many), File(root, "a"), KitArchives.Budget(maxBytes = 1_000_000, maxFiles = 20))
        }
        // Une « bombe » : très compressible, plus grosse que la limite une fois décompressée.
        val bomb = zip(mapOf("kit/silence.wav" to ByteArray(2_000_000)))
        assertTrue(bomb.size < 20_000)
        assertFailsWith<IllegalArgumentException> {
            KitArchives.extract(ByteArrayInputStream(bomb), File(root, "b"), KitArchives.Budget(maxBytes = 1_000_000, maxFiles = 100))
        }
        // Dans les limites : extraite normalement.
        assertEquals(30, KitArchives.extract(ByteArrayInputStream(many), File(root, "c")))
    }
}
