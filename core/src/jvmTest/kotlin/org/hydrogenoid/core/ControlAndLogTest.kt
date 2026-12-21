package org.hydrogenoid.core

import org.hydrogenoid.core.app.KitNames
import org.hydrogenoid.core.app.LiveRecording
import org.hydrogenoid.core.app.MidiMonitor
import org.hydrogenoid.core.app.MidiRouting
import org.hydrogenoid.core.app.MidiTarget
import org.hydrogenoid.core.app.OnlineKitIndexParser
import org.hydrogenoid.core.app.OnlineItemKind
import org.hydrogenoid.core.app.OnlineLibraryParser
import org.hydrogenoid.core.app.PadAction
import org.hydrogenoid.core.app.PadMap
import org.hydrogenoid.core.app.RecorderNames
import org.hydrogenoid.core.format.Json
import org.hydrogenoid.core.io.HttpOnlineKitService
import org.hydrogenoid.core.log.Log
import org.hydrogenoid.core.log.LogLevel
import org.hydrogenoid.core.log.SessionLog
import org.hydrogenoid.core.model.Instrument
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Pads de la DR-101, moniteur MIDI, kits en ligne, journal de session, noms pour le DP-008EX. */
class ControlAndLogTest {

    private fun resource(path: String): String =
        requireNotNull(javaClass.getResource("/$path")) { "missing $path" }.readText()

    @AfterTest
    fun detachLog() {
        Log.backend = null
    }

    // ------------------------------------------------------------------ JSON et kits en ligne

    @Test
    fun jsonParserIsTolerant() {
        val v = Json.parse("""{"a": [1, -2.5e2, true, null, "x\"\u00e9\n"], "b": {"c": "\&", }, }""") as Map<*, *>
        assertEquals(listOf(1.0, -250.0, true, null, "x\"é\n"), v["a"])
        assertEquals("&", (v["b"] as Map<*, *>)["c"])
        assertFailsWith<Json.JsonException> { Json.parse("""{"a": [1, 2}""") }
        assertFailsWith<Json.JsonException> { Json.parse("""{"a": 1} x""") }
    }

    @Test
    fun readsHydrogenOnlineIndex() {
        // Extrait réel de http://hydrogen-music.org/feeds/index.json (avec son échappement « \& » invalide).
        val kits = OnlineKitIndexParser.parse(resource("online/index-sample.json"))
        assertEquals(listOf("3355606kit", "Boss DR-110", "Roland_MC-307_CR78&Cheaps"), kits.map { it.name })
        val boss = kits[1]
        assertEquals("http://sourceforge.net/projects/hydrogen/files/Sound%20Libraries/Main%20sound%20libraries/Boss_DR-110.h2drumkit", boss.url)
        assertEquals("5debdfb050f639478725af134d315649f242142f84691ce1409cd9f56f6943be", boss.sha256)
        assertEquals(205614L, boss.sizeBytes)
        assertEquals("Boss_DR-110", boss.folderName)
        assertEquals(6, boss.instruments)
        val roland = kits[2]
        assertEquals("http://hydro.smoors.de/Roland_MC-307_CR78&Cheaps.h2drumkit", roland.url)
        // Description en texte riche de Qt : réduite au texte.
        assertFalse(roland.description.contains("<"), roland.description)

        assertEquals("Pedro Maurício", OnlineKitIndexParser.cleanText("Pedro Maur\u00c3\u00adcio"))
        assertEquals("Ã la carte", OnlineKitIndexParser.cleanText("Ã la carte"))
        // Adresses avec espace ou « & » : encodées comme le fait Hydrogen.
        assertEquals("http://hydro.smoors.de/Denon%20CRB-90.h2drumkit", HttpOnlineKitService.encodeUrl("http://hydro.smoors.de/Denon CRB-90.h2drumkit"))
        assertEquals(roland.url, HttpOnlineKitService.encodeUrl(roland.url))
        assertEquals("http://x/%C3%A9t%C3%A9%20a%20b.h2drumkit?q=%3C", HttpOnlineKitService.encodeUrl("http://x/été a%20b.h2drumkit?q=<"))

        val legacy = OnlineKitIndexParser.parse(resource("online/drumkit_list-sample.xml"))
        assertEquals(3, legacy.size)
        assertTrue(legacy.any { it.name == "Audiophob" && it.url == "http://hydro.smoors.de/Audiophob.h2drumkit" })
        assertTrue(legacy.all { it.sha256.isEmpty() && it.description.none { c -> c == '<' } })
    }

    // ------------------------------------------------------------------ pads de la DR-101

    private fun kit(vararg notes: Int) = notes.mapIndexed { i, n -> Instrument(id = i, name = "I$i", midiOutNote = n) }

    @Test
    fun hydrogenNoteMappingWithoutLearnedPads() {
        val instruments = kit(36, 38, 42)
        val r = MidiRouting.build(instruments, PadMap(), padPage = 0, channel = -1)
        assertEquals(MidiTarget.Sound(1, 1), r.target(38))
        // Note inconnue : règle d'Hydrogen « note - 36 ».
        assertEquals(MidiTarget.Sound(2, 2), r.target(42))
        assertEquals(MidiTarget.Sound(0, 0), r.target(36))
        assertEquals(MidiTarget.Sound(1, 1), r.target(37))   // 37 - 36 = 1
        assertEquals(MidiTarget.Unmapped, r.target(20))
        assertTrue(r.accepts(9))
        val ch10 = MidiRouting.build(instruments, PadMap(), 0, channel = 9)
        assertTrue(ch10.accepts(9))
        assertFalse(ch10.accepts(0))
    }

    @Test
    fun learnedPadsFollowTheScreenAndCarryActions() {
        val instruments = (0 until 18).map { Instrument(id = it, name = "I$it", midiOutNote = 36 + it) }
        // DR-101 en « User Map » : notes quelconques, apprises pad par pad.
        var map = PadMap()
        val dr101 = listOf(60, 61, 62, 63, 64, 65, 66, 67, 68, 69, 70, 71, 72, 73, 74, 75)
        dr101.forEachIndexed { pad, note -> map = map.withNote(pad, note) }
        map = map.copy(enabled = true).withAction(15, PadAction.PLAY_PAUSE)
        val r = MidiRouting.build(instruments, map, padPage = 0, channel = -1)
        assertEquals(MidiTarget.Sound(0, 0), r.target(60))
        assertEquals(MidiTarget.Sound(14, 14), r.target(74))
        assertEquals(MidiTarget.Action(PadAction.PLAY_PAUSE, 15), r.target(75))
        // Une note non apprise garde la règle d'Hydrogen.
        assertEquals(MidiTarget.Sound(2, 2), r.target(38))
        // Page 17–18 : le pad 1 joue l'instrument 17, le pad 3 n'a pas d'instrument.
        val page2 = MidiRouting.build(instruments, map, padPage = 1, channel = -1)
        assertEquals(MidiTarget.Sound(16, 0), page2.target(60))
        assertEquals(MidiTarget.Unmapped, page2.target(62))
        // Note déjà apprise sur un autre pad : déplacée.
        val moved = map.withNote(3, 60)
        assertEquals(-1, moved.notes[0])
        assertEquals(60, moved.notes[3])
        // Pad 14 : joue le pattern n° 3.
        val withPattern = map.withPattern(13, 2)
        assertEquals(PadAction.SELECT_PATTERN, withPattern.actions[13])
        assertEquals(2, withPattern.patterns[13])
        assertEquals(MidiTarget.Action(PadAction.SELECT_PATTERN, 13), MidiRouting.build(instruments, withPattern, 0, -1).target(73))
        // Sauvegarde dans les réglages.
        val back = PadMap.parse(withPattern.serializeNotes(), withPattern.serializeActions(), "true", withPattern.serializePatterns())
        assertEquals(withPattern, back)
        assertFalse(PadMap.parse("", null, "true").enabled)
    }

    @Test
    fun monitorDescribesMessages() {
        assertEquals("Note 36 (Bass Drum 1), vélocité 100, canal 10", MidiMonitor.describe(0x99, 36, 100))
        assertEquals("Fin de note 36, canal 10", MidiMonitor.describe(0x99, 36, 0))
        assertEquals("Contrôleur (CC) 7 = 64, canal 1", MidiMonitor.describe(0xB0, 7, 64))
        assertEquals("Changement de programme 5, canal 2", MidiMonitor.describe(0xC1, 4, 0))
        assertEquals("Start", MidiMonitor.describe(0xFA, 0, 0))
        assertEquals("Position (SPP) 16 doubles-croches", MidiMonitor.describe(0xF2, 16, 0))
        val m = MidiMonitor()
        assertFalse(m.clockRunning())
        repeat(30) {
            m.clockPulse()
            Thread.sleep(5)
        }
        assertTrue(m.clockRunning())
        val bpm = assertNotNull(m.clockBpm)
        // 5 ms entre impulsions ≈ 500 BPM (le sommeil réel est un peu plus long).
        assertTrue(bpm in 200f..520f, "bpm $bpm")
    }

    @Test
    fun shortNamesForTheDp008ex() {
        assertEquals("DEMOHYDR", RecorderNames.shortName("Démo Hydrogenoid"))
        assertEquals("GMKITDEM", RecorderNames.shortName("GM kit demo #1"))
        assertEquals("BATTERIE", RecorderNames.shortName("¿¡ ♪ !"))
        assertEquals("CAFE", RecorderNames.shortName("café"))
    }

    // ------------------------------------------------------------------ journal de session

    @Test
    fun sessionLogFilesRotationAndCrashDetection() {
        val dir = Files.createTempDirectory("h2log").toFile()
        try {
            val first = SessionLog.start(dir, listOf("Version : test"), keepSessions = 3)
            Log.i("midi", "DR-101 connectée")
            Log.d("midi") { "jamais écrit : journal détaillé inactif" }
            first.verbose = true
            Log.d("midi") { "Note 36" }
            Log.e("export", "Échec", IllegalStateException("disque plein"))
            assertNull(first.previousSession)
            val recent = first.recent()
            assertEquals(listOf(LogLevel.INFO, LogLevel.DEBUG, LogLevel.ERROR), recent.map { it.level })
            val firstFile = File(assertNotNull(first.currentFile))
            // Pas de fermeture : comme un plantage.
            val text = firstFile.readText()
            assertTrue(text.startsWith("# Hydrogenoid — journal de session"))
            assertTrue(text.contains("INFO       midi          DR-101 connectée"), text)
            assertTrue(text.contains("java.lang.IllegalStateException: disque plein"))
            assertFalse(text.contains("jamais écrit"))

            Thread.sleep(5)   // noms de fichiers à la milliseconde
            val second = SessionLog.start(dir, emptyList(), keepSessions = 3)
            val previous = assertNotNull(second.previousSession)
            assertEquals(firstFile.name, previous.fileName)
            assertFalse(previous.endedCleanly)
            assertEquals("Échec", SessionLog.messageOf(previous.lastLine))
            second.close()
            Thread.sleep(5)
            val third = SessionLog.start(dir, emptyList(), keepSessions = 3)
            assertTrue(assertNotNull(third.previousSession).endedCleanly)
            third.close()
            repeat(2) {
                Thread.sleep(5)
                SessionLog.start(dir, emptyList(), keepSessions = 3).close()
            }
            assertEquals(3, dir.listFiles()!!.count { it.name.startsWith("session-") })

            val export = File(dir, "export.txt")
            Thread.sleep(5)
            SessionLog.start(dir, emptyList(), keepSessions = 3).apply {
                exportTo(export.absolutePath, sessions = 2)
                close()
            }
            val exported = export.readText()
            assertEquals(2, Regex("========== session-").findAll(exported).count())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun sessionLogStopsWritingWhenFull() {
        val dir = Files.createTempDirectory("h2logfull").toFile()
        try {
            val log = SessionLog.start(dir, emptyList(), maxFileBytes = 2000)
            repeat(100) { Log.i("test", "ligne $it") }
            log.close()
            val file = File(log.currentFile!!)
            assertTrue(file.length() < 2300, "taille ${file.length()}")
            assertTrue(file.readText().contains("Journal plein"))
            assertEquals(101, log.recent(1000).size)   // l'écran garde tout (100 lignes + fin de session)
        } finally {
            dir.deleteRecursively()
        }
    }
}

class FileStorageConcurrencyTest {
    @Test
    fun concurrentSettingsWritesNeverLoseTheFile() {
        val dir = java.nio.file.Files.createTempDirectory("h2store").toFile()
        try {
            val storage = org.hydrogenoid.core.io.FileStorage(dir)
            val pool = java.util.concurrent.Executors.newFixedThreadPool(8)
            val tasks = (1..200).map { n ->
                pool.submit { storage.saveSettings(mapOf("cle" to n.toString(), "fixe" to "oui")) }
            }
            tasks.forEach { it.get() }
            pool.shutdown()
            val loaded = storage.loadSettings()
            assertEquals("oui", loaded["fixe"], "le fichier de réglages existe et est complet")
            assertTrue(loaded["cle"]!!.toInt() in 1..200)
            val leftovers = dir.walk().filter { it.name.endsWith(".tmp") }.toList()
            assertTrue(leftovers.isEmpty(), "pas de fichier temporaire laissé : $leftovers")
        } finally {
            dir.deleteRecursively()
        }
    }
}

class OnlineLibraryParserTest {
    @Test
    fun readsTheHydrogenPatternAndSongIndex() {
        val json = """
            {"version": "0.1.0", "created": "2026-05-27T21:16:12", "patternCount": 3, "songCount": 1, "drumkitCount": 0,
             "patterns": [
              {"type": "pattern", "name": "Zouk", "url": "https://raw.githubusercontent.com/x/main/Patterns/YamahaVintageKit/Zouk.h2pattern",
               "hash": "ABCDEF0123456789abcdef0123456789abcdef0123456789abcdef0123456789", "author": "A <a@b.c>", "size": 4091, "notes": 15},
              {"type": "pattern", "name": "5-4 meter", "url": "https://raw.githubusercontent.com/x/main/Patterns/YamahaVintageKit/5-4 meter.h2pattern",
               "hash": "court", "description": "rhythme for 5 times bar (5/4)", "notes": 15},
              {"type": "pattern", "name": "Sans adresse", "url": "ftp://exemple/p.h2pattern"}
             ],
             "songs": [
              {"type": "song", "name": "AfroClub", "url": "https://raw.githubusercontent.com/x/main/Songs/260_Drum_Machine_Patterns_from_RP_Bardet/AfroCub.h2song",
               "description": "...", "license": "CC-BY-SA", "patterns": 15, "size": 143181}
             ],
             "drumkits": [], "hash": "x"}
        """.trimIndent()
        val (patterns, songs) = OnlineLibraryParser.parse(json)
        assertEquals(listOf("5-4 meter", "Zouk"), patterns.map { it.name }, "triés par dossier puis par nom ; adresse non HTTP ignorée")
        val zouk = patterns[1]
        assertEquals("abcdef0123456789abcdef0123456789abcdef0123456789abcdef0123456789", zouk.sha256)
        assertEquals("", patterns[0].sha256, "empreinte invalide ignorée")
        assertEquals("YamahaVintageKit", zouk.folder)
        assertEquals("A", zouk.author)
        assertEquals(15, zouk.count)
        assertEquals("5-4 meter.h2pattern", patterns[0].fileName)
        val song = songs.single()
        assertEquals(OnlineItemKind.SONG, song.kind)
        assertEquals("260 Drum Machine Patterns from RP Bardet", song.folder)
        assertEquals("", song.description)
        assertEquals(15, song.count)
        assertEquals("Demo 1.h2pattern", OnlineLibraryParser.decodePath("Demo%201.h2pattern"))
        assertEquals("Café", OnlineLibraryParser.decodePath("Caf%C3%A9"))
        assertEquals("100%", OnlineLibraryParser.decodePath("100%"))
        // Noms de kits : GMkit (ancien nom) = GMRockKit ; casse et ponctuation ignorées.
        assertTrue(KitNames.same("gmkit", "GMRockKit"))
        assertTrue(KitNames.same("TR808 Emulation Kit", "TR808EmulationKit"))
        assertFalse(KitNames.same("YamahaVintageKit", "GMRockKit"))
        assertFalse(KitNames.same("", ""))
    }
}

class LiveRecordingTest {
    @Test
    fun hitsSnapToTheGridOrStayAtTheTick() {
        // Double croche = 12 ticks (48 par noire).
        assertEquals(12, LiveRecording.position(13.4, 192, 12))
        assertEquals(24, LiveRecording.position(18.0, 192, 12), "à mi-chemin : la case suivante")
        assertEquals(0, LiveRecording.position(189.0, 192, 12), "juste avant la fin : premier temps")
        // Sans quantification : au tick le plus proche.
        assertEquals(13, LiveRecording.position(13.4, 192, 1))
        assertEquals(191, LiveRecording.position(190.6, 192, 1))
        assertEquals(0, LiveRecording.position(191.7, 192, 1))
        // Colonne plus longue que le pattern (pattern court dans une colonne longue).
        assertEquals(36, LiveRecording.position(132.0, 96, 12))
    }
}

class SettingsCodecTest {
    @Test
    fun everySettingSurvivesARoundTrip() {
        val changed = org.hydrogenoid.core.app.AppState().copy(
            metronomeOn = true, midiAutoConnect = false, padPage = 1, logVerbose = true, countInBars = 2,
            keepScreenOn = false, recordQuantize = false, audioBufferFrames = 512, audioDevice = "Carte USB",
            interpolation = org.hydrogenoid.core.engine.Interpolation.HERMITE,
            resolution = org.hydrogenoid.core.app.GridResolution.entries.last(),
            midiSettings = org.hydrogenoid.core.engine.MidiSettings(channel = 9, clockSync = true, transportFollow = true, syncOffsetMs = 12f),
            exportSettings = org.hydrogenoid.core.app.AppState().exportSettings.copy(sampleRate = 48000, tailSeconds = 1.5f, loops = 3, includeMetronome = true),
            padMap = org.hydrogenoid.core.app.AppState().padMap.withAction(3, PadAction.STOP).withNote(0, 61),
        )
        val saved = org.hydrogenoid.core.app.SettingsCodec.encode(changed, "DR-101", mapOf("autre.cle" to "gardée", "midi.device" to "vieux"))
        assertEquals("gardée", saved["autre.cle"], "clé inconnue conservée")
        assertNull(saved["midi.device"], "ancienne clé retirée")
        assertEquals("DR-101", org.hydrogenoid.core.app.SettingsCodec.midiDeviceName(saved))
        val back = org.hydrogenoid.core.app.SettingsCodec.decode(saved, org.hydrogenoid.core.app.AppState())
        assertEquals(changed, back)
    }

    @Test
    fun missingOrBrokenValuesGiveDefaults() {
        val back = org.hydrogenoid.core.app.SettingsCodec.decode(
            mapOf("record.countIn" to "99", "audio.bufferFrames" to "-5", "audio.interpolation" to "???", "ui.resolution" to "x"),
            org.hydrogenoid.core.app.AppState(),
        )
        assertEquals(2, back.countInBars)
        assertEquals(0, back.audioBufferFrames)
        assertEquals(org.hydrogenoid.core.engine.Interpolation.LINEAR, back.interpolation)
        assertEquals(44100, back.exportSettings.sampleRate)
    }
}
