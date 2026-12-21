package org.hydrogenoid.core

import org.hydrogenoid.core.app.SongEdits
import org.hydrogenoid.core.format.DrumkitFormat
import org.hydrogenoid.core.format.H2PatternFormat
import org.hydrogenoid.core.format.H2SongFormat
import org.hydrogenoid.core.format.MidiFileReader
import org.hydrogenoid.core.format.MidiSongConverter
import org.hydrogenoid.core.format.NoteKey
import org.hydrogenoid.core.format.panToLR
import org.hydrogenoid.core.format.ratioPan
import org.hydrogenoid.core.io.KitArchives
import org.hydrogenoid.core.model.PlaybackMode
import org.hydrogenoid.core.model.SampleSelection
import org.hydrogenoid.core.xml.XmlElement
import org.hydrogenoid.core.xml.XmlParser
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class FormatsTest {

    private fun resource(path: String): File =
        File(requireNotNull(javaClass.getResource("/hydrogen-tests/$path")) { "missing $path" }.toURI())

    private val songsDir get() = resource("songs")
    private val bundledKits = File("../resources/drumkits")

    @Test
    fun xmlEntitiesAndFloats() {
        val e = XmlParser.parse("<?xml version=\"1.0\"?><a x=\"1&amp;2\"><b>&lt;c&gt; &#233;t&#xE9;</b><![CDATA[<raw>]]></a>")
        assertEquals("1&2", e.attributes["x"])
        assertEquals("<c> été", e.string("b"))
        assertEquals("1", XmlElement.formatFloat(1f))
        assertEquals("0.5", XmlElement.formatFloat(0.5f))
        assertEquals("0.202899", XmlElement.formatFloat(0.202899f))
        assertEquals("1.33333", XmlElement.formatFloat(1.33333f))
        assertEquals("-0.3", XmlElement.formatFloat(-0.3f))
        assertEquals("115", XmlElement.formatFloat(115f))
    }

    @Test
    fun noteKeysAndPans() {
        assertEquals(0 to 0, NoteKey.parse("C0"))
        assertEquals(6 to -1, NoteKey.parse("Fs-1"))
        assertEquals("Bf2", NoteKey.format(10, 2))
        for (p in listOf(-1f, -0.4f, 0f, 0.3f, 1f)) {
            val (l, r) = panToLR(p)
            assertTrue(abs(ratioPan(l, r) - p) < 1e-6f, "pan $p")
        }
    }

    @Test
    fun allHydrogenSongVersionsParse() {
        val files = songsDir.listFiles { f -> f.extension == "h2song" }!!.sortedBy { it.name }
        assertTrue(files.size >= 15)
        for (f in files) {
            val song = H2SongFormat.parse(f.readText())
            assertTrue(song.instruments.isNotEmpty(), "${f.name}: instruments")
            assertTrue(song.patterns.isNotEmpty(), "${f.name}: patterns")
            for (column in song.sequence) for (i in column) assertTrue(i in song.patterns.indices, "${f.name}: sequence")
            val ids = song.instruments.map { it.id }.toSet()
            val notes = song.patterns.flatMap { it.notes }
            assertTrue(notes.isNotEmpty(), "${f.name}: notes")
            assertTrue(notes.count { it.instrumentId in ids } >= notes.size * 9 / 10, "${f.name}: note instruments")
        }
    }

    @Test
    fun demoSongContent() {
        val f = File(songsDir, "GM_kit_demo1.h2song")
        val song = H2SongFormat.parse(f.readText())
        assertEquals("GM kit demo #1", song.name)
        assertEquals(115f, song.bpm)
        assertEquals(0.14f, song.humanizeTime)
        assertEquals(0.26f, song.humanizeVelocity)
        assertEquals(PlaybackMode.SONG, song.mode)
        assertEquals(11, song.sequence.size)
        assertEquals("GMRockKit", song.instruments.first().drumkitName)
        val xmlNotes = Regex("<note>").findAll(f.readText()).count()
        assertEquals(xmlNotes, song.patterns.sumOf { it.notes.size })
    }

    @Test
    fun songRoundTripIsLossless() {
        for (f in songsDir.listFiles { x -> x.extension == "h2song" }!!) {
            val song = H2SongFormat.parse(f.readText())
            val again = H2SongFormat.parse(H2SongFormat.write(song))
            assertEquals(song.copy(ladspaXml = ""), again.copy(ladspaXml = ""), "round trip ${f.name}")
        }
    }

    @Test
    fun futureSongUsesEmbeddedKit() {
        val song = H2SongFormat.parse(File(songsDir, "future.h2song").readText())
        assertTrue(song.instruments.isNotEmpty())
        assertTrue(song.patterns.flatMap { it.notes }.all { n -> song.instruments.any { it.id == n.instrumentId } })
    }

    @Test
    fun bundledKitsParse() {
        val gm = DrumkitFormat.parse(File(bundledKits, "GMRockKit/drumkit.xml").readText(), "x")
        assertEquals("GMRockKit", gm.name)
        assertTrue(gm.instruments.size >= 16)
        val kick = gm.instruments.first()
        assertEquals("Kick", kick.name)
        assertEquals(5, kick.components.single().layers.size)
        assertEquals(SampleSelection.VELOCITY, kick.sampleSelection)
        for (inst in gm.instruments) for (c in inst.components) for (l in c.layers) {
            assertTrue(File(bundledKits, "GMRockKit/${l.filename}").isFile, "sample ${l.filename}")
        }
        val tr = DrumkitFormat.parse(File(bundledKits, "TR808EmulationKit/drumkit.xml").readText(), "x")
        assertTrue(tr.instruments.all { i -> i.components.flatMap { it.layers }.all { it.filename.endsWith(".flac") } })
        // Écriture puis relecture du kit : identique.
        val again = DrumkitFormat.parse(DrumkitFormat.write(gm), "x")
        assertEquals(gm.instruments.map { it.copy(drumkitPath = "") }, again.instruments.map { it.copy(drumkitPath = "") })
    }

    @Test
    fun legacyKitsParse() {
        for (name in listOf("kit-0.9.3", "kit-1.2.3")) {
            val kit = DrumkitFormat.parse(resource("kits/$name/drumkit.xml").readText(), "x")
            assertTrue(kit.instruments.isNotEmpty(), name)
            assertTrue(kit.instruments.any { it.components.isNotEmpty() }, name)
        }
    }

    @Test
    fun h2drumkitArchivesExtract() {
        val kits = resource("kits").listFiles { f -> f.extension == "h2drumkit" }!!
        assertTrue(kits.size >= 4)
        for (archive in kits) {
            val dir = Files.createTempDirectory("h2kit").toFile()
            try {
                val n = archive.inputStream().use { KitArchives.extract(it, dir) }
                assertTrue(n > 0, archive.name)
                val xml = dir.walkTopDown().firstOrNull { it.name == "drumkit.xml" }
                assertNotNull(xml, "drumkit.xml in ${archive.name}")
                val kit = DrumkitFormat.parse(xml.readText(), xml.parent)
                assertTrue(kit.name.isNotBlank())
            } finally {
                dir.deleteRecursively()
            }
        }
    }

    @Test
    fun h2drumkitExportRoundTrip() {
        val src = File(bundledKits, "TR808EmulationKit")
        val out = ByteArrayOutputStream()
        KitArchives.createH2Drumkit(src, "TR808EmulationKit", out)
        val dir = Files.createTempDirectory("h2export").toFile()
        try {
            KitArchives.extract(out.toByteArray().inputStream(), dir)
            for (f in src.listFiles()!!) {
                val copy = File(dir, "TR808EmulationKit/${f.name}")
                assertTrue(copy.isFile, f.name)
                assertTrue(copy.readBytes().contentEquals(f.readBytes()), f.name)
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun patternsParse() {
        for (f in resource("patterns").listFiles()!!) {
            val p = H2PatternFormat.parse(f.readText())
            assertTrue(p.pattern.notes.isNotEmpty(), f.name)
            val again = H2PatternFormat.parse(H2PatternFormat.write(p))
            assertEquals(p.pattern, again.pattern, f.name)
            assertEquals(p.drumkitName, again.drumkitName, f.name)
        }
        // Ancien format (Hydrogen 0.9 à 1.1, celui des patterns partagés) : kit dans <pattern_for_drumkit>.
        assertEquals("Millo-Drums_v.1", H2PatternFormat.parse(resource("patterns").resolve("legacy_pattern.h2pattern").readText()).drumkitName)
        assertEquals("GMRockKit", H2PatternFormat.parse(resource("patterns").resolve("pat.h2pattern").readText()).drumkitName)
    }

    @Test
    fun midiExportImportRoundTrip() {
        val song = H2SongFormat.parse(File(songsDir, "GM_kit_demo1.h2song").readText())
        val bytes = MidiSongConverter.export(song, multiTrack = true)
        val midi = MidiFileReader.read(bytes)
        assertEquals(1, midi.format)
        assertEquals(192, midi.division)
        val expectedNotes = song.sequence.sumOf { col ->
            col.sumOf { p -> song.patterns[p].notes.count { !it.noteOff && it.position < song.patterns[p].length } }
        }
        assertEquals(expectedNotes, midi.tracks.sumOf { t -> t.events.count { it.isNoteOn } })

        val imported = MidiSongConverter.import(bytes, song.copy(patterns = emptyList(), sequence = emptyList()))
        assertEquals(0, imported.skippedNotes)
        assertEquals(song.sequence.size, imported.song.sequence.size)
        // Même rythme : mêmes positions par mesure.
        for ((c, column) in song.sequence.withIndex()) {
            val expected = column.flatMap { song.patterns[it].notes }.map { it.position to it.instrumentId }.toSet()
            val got = imported.song.sequence[c].flatMap { imported.song.patterns[it].notes }.map { it.position to it.instrumentId }.toSet()
            assertEquals(expected, got, "column $c")
        }
        // Les mesures identiques partagent un pattern.
        assertTrue(imported.song.patterns.size <= song.sequence.size)
    }

    @Test
    fun songEditsKeepSequenceConsistent() {
        val song = H2SongFormat.parse(File(songsDir, "GM_kit_demo1.h2song").readText())
        val (withNew, idx) = SongEdits.addPattern(song, "Nouveau", at = 0)
        assertEquals(0, idx)
        assertEquals(song.sequence.map { c -> c.map { it + 1 } }, withNew.sequence)
        val back = SongEdits.deletePattern(withNew, 0)
        assertEquals(song.sequence, back.sequence)
        val toggled = SongEdits.toggleCell(song, 20, 0)
        assertEquals(21, toggled.sequence.size)
        assertEquals(song.sequence, SongEdits.toggleCell(toggled, 20, 0).sequence)
        val p = song.patterns[0]
        val inst = song.instruments[0].id
        val added = SongEdits.toggleNote(p, 6, inst)
        assertEquals(p.notes.size + 1, added.notes.size)
        assertEquals(p.notes.toSet(), SongEdits.toggleNote(added, 6, inst).notes.toSet())
    }
}
