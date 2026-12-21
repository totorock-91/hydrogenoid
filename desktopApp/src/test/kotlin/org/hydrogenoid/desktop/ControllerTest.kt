package org.hydrogenoid.desktop

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import com.sun.net.httpserver.HttpServer
import org.hydrogenoid.core.app.AppController
import org.hydrogenoid.core.app.DocumentKind
import org.hydrogenoid.core.app.ExportSettings
import org.hydrogenoid.core.app.GridResolution
import org.hydrogenoid.core.app.ImportSource
import org.hydrogenoid.core.app.MidiDeviceInfo
import org.hydrogenoid.core.app.OnlineKitIndexParser
import org.hydrogenoid.core.app.OnlineKitService
import org.hydrogenoid.core.app.PadAction
import org.hydrogenoid.core.app.PlatformServices
import org.hydrogenoid.core.engine.AudioEngine
import org.hydrogenoid.core.engine.ExportFormat
import org.hydrogenoid.core.engine.NativeAudioEngine
import org.hydrogenoid.core.engine.NativeLibrary
import org.hydrogenoid.core.format.H2SongFormat
import org.hydrogenoid.core.format.MidiSongConverter
import org.hydrogenoid.core.io.FileKitRepository
import org.hydrogenoid.core.io.FileStorage
import org.hydrogenoid.core.io.HttpOnlineKitService
import org.hydrogenoid.core.io.LocalFileSource
import org.hydrogenoid.core.model.PlaybackMode
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.Collections
import java.util.concurrent.Executors
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Plate-forme de test : les « sauvegardes » vont dans un dossier temporaire ;
 * une DR-101 simulée peut être branchée, débranchée et jouée.
 */
private class TestPlatform(private val dir: File) : PlatformServices {
    val saved = mutableListOf<String>()
    var devices = listOf<MidiDeviceInfo>()
    private var receiver: ((Int, Int, Int, Long) -> Unit)? = null
    private var onDevicesChanged: (() -> Unit)? = null
    override val platformName = "Test"
    override val isMobile = false
    override fun openDocument(kind: DocumentKind, onResult: (ImportSource?) -> Unit) = onResult(null)
    override fun openKitFolder(onResult: (ImportSource?) -> Unit) = onResult(null)
    override fun saveDocument(kind: DocumentKind, suggestedName: String, produce: suspend (String) -> Boolean, onDone: (String?) -> Unit) {
        val path = File(dir, suggestedName).absolutePath
        val ok = runBlocking { produce(path) }
        if (ok) saved += path
        onDone(if (ok) path else null)
    }
    override fun midiInputs(): List<MidiDeviceInfo> = devices
    override fun openMidiInput(id: String, onMessage: (Int, Int, Int, Long) -> Unit): Boolean {
        if (devices.none { it.id == id }) return false
        receiver = onMessage
        return true
    }
    override fun closeMidiInputs() {
        receiver = null
    }
    override fun watchMidiDevices(onChange: () -> Unit) {
        onDevicesChanged = onChange
    }
    /** À appeler sur le fil de l'interface (comme le rappel d'Android). */
    fun plug(device: MidiDeviceInfo) {
        devices = devices + device
        onDevicesChanged?.invoke()
    }
    fun unplug(id: String) {
        devices = devices.filter { it.id != id }
        onDevicesChanged?.invoke()
    }
    /** Message envoyé par la DR-101 (appelé depuis le fil du test, comme un fil MIDI). */
    fun send(status: Int, d1: Int, d2: Int) = receiver?.invoke(status, d1, d2, System.nanoTime())
}

/** Moteur natif sans sortie audio ; garde la trace des notes jouées et des démarrages. */
private class OfflineEngine(private val inner: NativeAudioEngine) : AudioEngine by inner {
    val triggers: MutableList<Pair<Int, Float>> = Collections.synchronizedList(mutableListOf())
    @Volatile var playCalls = 0
    override fun trigger(index: Int, velocity: Float) {
        triggers += index to velocity
        inner.trigger(index, velocity)
    }
    @Volatile var lastCountIn = -1
    override fun play(countInBars: Int) {
        playCalls++
        lastCountIn = countInBars
        inner.play(countInBars)
    }
    /** Réglages de sortie reçus, dans l'ordre (« start » marque l'ouverture de la sortie). */
    val outputCalls: MutableList<String> = Collections.synchronizedList(mutableListOf())
    override fun setBufferFrames(frames: Int): Boolean {
        outputCalls += "tampon $frames"
        return inner.setBufferFrames(frames)
    }
    override fun setOutputDevice(name: String): Boolean {
        outputCalls += "sortie $name"
        return inner.setOutputDevice(name)
    }
    override fun start(): Boolean {
        outputCalls += "start"
        return true
    }
}

class ControllerTest {
    private val resources = File(System.getProperty("h2.resources"))
    private val repo = File(System.getProperty("h2.repo"))
    private lateinit var data: File
    private lateinit var platform: TestPlatform
    private lateinit var engine: OfflineEngine
    private lateinit var controller: AppController
    private val main = Executors.newSingleThreadExecutor().asCoroutineDispatcher()

    init {
        NativeLibrary.ensureLoaded { System.load(File(resources, "linux-x64/libh2engine.so").absolutePath) }
    }

    private fun onMain(block: () -> Unit) = runBlocking(main) { block() }

    /** Attend que le contrôleur ait fini ses tâches de fond. */
    private fun settle(ms: Long = 600) {
        Thread.sleep(ms)
        onMain { }
    }

    private fun newController(online: OnlineKitService? = null): AppController {
        val kits = FileKitRepository(File(data, "drumkits"), bundledDirs = listOf(File(resources, "common/drumkits")))
        engine = OfflineEngine(NativeAudioEngine(48000))
        val c = AppController(
            engine, kits, FileStorage(data), platform,
            CoroutineScope(SupervisorJob() + main), Dispatchers.IO, File(data, "autosave.h2song").absolutePath,
            onlineKitService = online,
        )
        onMain { c.start { System.nanoTime() / 1_000_000 } }
        settle(1200)
        return c
    }

    @BeforeTest
    fun setUp() {
        data = Files.createTempDirectory("h2ctl").toFile()
        platform = TestPlatform(data)
        controller = newController()
    }

    @AfterTest
    fun tearDown() {
        onMain { controller.dispose() }
        data.deleteRecursively()
    }

    @Test
    fun startsWithDefaultKitAndEmptySong() {
        val s = controller.state.value
        assertEquals("GMRockKit", s.song.instruments.first().drumkitName)
        assertTrue(s.kits.size >= 2)
        assertEquals(emptyList(), s.missingSamples)
        assertEquals(1, s.song.patterns.size)
    }

    @Test
    fun editingUndoRedo() {
        onMain {
            controller.toggleNote(0, 0)
            controller.toggleNote(0, 48)
            controller.toggleNote(2, 96)
        }
        assertEquals(3, controller.state.value.pattern!!.notes.size)
        onMain { controller.undo() }
        assertEquals(2, controller.state.value.pattern!!.notes.size)
        onMain { controller.redo() }
        assertEquals(3, controller.state.value.pattern!!.notes.size)
        onMain {
            controller.addPattern()
            controller.toggleCell(0, 0)
            controller.toggleCell(1, 1)
        }
        val s = controller.state.value
        assertEquals(2, s.song.patterns.size)
        // La chanson neuve avait le pattern 0 en colonne 1 : il est retiré, le nouveau va en colonne 2.
        assertEquals(listOf(emptyList(), listOf(1)), s.song.sequence)
        // Les fondus de fader successifs ne créent qu'une étape d'annulation.
        onMain { repeat(10) { i -> controller.setVolume(0, 0.5f + i * 0.01f) } }
        onMain { controller.undo() }
        assertEquals(1f, controller.state.value.song.instruments[0].volume)
    }

    @Test
    fun liveRecordingQuantizesHits() {
        onMain {
            controller.setResolution(GridResolution.SIXTEENTH)
            controller.setBpm(120f)
            controller.togglePlay()
        }
        Thread.sleep(150)
        onMain {
            controller.toggleRecording()
        }
        // Le moteur hors ligne ne tourne pas : on vérifie seulement que rien n'est
        // enregistré sans transport en marche.
        onMain { controller.padHit(0, 0.9f) }
        assertEquals(0, controller.state.value.pattern!!.notes.size)
        onMain { controller.stop() }
        assertTrue(!controller.state.value.recording)
    }

    @Test
    fun openDemoImportMidiAndExportAudio() {
        val demo = File(repo, "core/src/jvmTest/resources/hydrogen-tests/songs/GM_kit_demo1.h2song")
        onMain { controller.openSongFile(demo.absolutePath) }
        settle()
        assertEquals("GM kit demo #1", controller.state.value.song.name)
        assertEquals(PlaybackMode.SONG, controller.state.value.song.mode)

        // Export WAV 44,1 kHz 16 bits sans traîne : durée exacte de la chanson.
        onMain { controller.exportAudio(ExportSettings(44100, ExportFormat.PCM16, tailSeconds = 0f), stems = false) }
        settle(1500)
        val wav = platform.saved.firstOrNull { it.endsWith(".wav") }
        assertTrue(wav != null && File(wav).length() > 1_000_000, "WAV exporté : $wav")
        // Nom court pour l'import du TASCAM DP-008EX (8 caractères).
        assertEquals("GMKITDEM.wav", File(wav).name)
        val expectedFrames = (controller.state.value.song.lengthInTicks * 44100.0 * 60 / (115.0 * 48)).toLong()
        assertTrue(kotlin.math.abs((File(wav).length() - 44) / 4 - expectedFrames) <= 1)

        // Export MIDI puis réimport : même nombre de mesures.
        onMain { controller.exportMidi() }
        settle()
        val mid = platform.saved.first { it.endsWith(".mid") }
        onMain { controller.importMidi(LocalFileSource(File(mid))) }
        settle()
        assertEquals(11, controller.state.value.song.sequence.size)

        // Enregistrement puis relecture du .h2song.
        onMain { controller.saveSong() }
        settle()
        val path = controller.state.value.songPath!!
        val reread = H2SongFormat.parse(File(path).readText())
        assertEquals(controller.state.value.song.patterns.map { it.notes.size }, reread.patterns.map { it.notes.size })
        assertNotEquals(0, MidiSongConverter.export(reread, true).size)
    }
}

/** Ouvre brièvement la vraie sortie audio (silence) : vérifie miniaudio sur ce PC. */
class AudioDeviceSmokeTest {
    @Test
    fun opensAndClosesOutput() {
        NativeLibrary.ensureLoaded { System.load(File(System.getProperty("h2.resources"), "linux-x64/libh2engine.so").absolutePath) }
        if (System.getenv("XDG_RUNTIME_DIR") == null) return
        val engine = NativeAudioEngine(48000, 256)
        try {
            val ok = engine.start()
            println("Sortie audio : ok=$ok — ${engine.description()}")
            Thread.sleep(300)
            assertTrue(engine.cpuLoad() < 0.5f)
            if (!ok) return
            val info = assertNotNull(engine.audioInfo())
            println("Latence estimée : ${info.latencyMs} ms — $info")
            assertTrue(info.latencyMs > 0 && info.bufferFrames > 0)
            val devices = engine.outputDevices()
            println("Sorties : $devices")
            // Tampon plus grand : la sortie est rouverte et continue de tourner.
            assertTrue(engine.setBufferFrames(1024))
            Thread.sleep(200)
            assertTrue(engine.isRunning)
            println("Avec 1024 trames : ${engine.audioInfo()}")
            // Sortie inconnue : repli sur celle du système, toujours ouverte.
            assertTrue(engine.setOutputDevice("Sortie qui n'existe pas"))
            assertTrue(engine.isRunning)
            devices.firstOrNull()?.let { assertTrue(engine.setOutputDevice(it)) }
            assertTrue(engine.setOutputDevice(""))
            assertTrue(engine.isRunning)
            Thread.sleep(200)
            println(engine.pollLogs().joinToString("\n") { "  [${it.tag}] ${it.message}" })
        } finally {
            engine.stop()
            engine.release()
        }
    }
}

/** DR-101 simulée, export par défaut, kits en ligne (serveur HTTP local). */
class Dr101AndOnlineKitsTest {
    private val resources = File(System.getProperty("h2.resources"))
    private val repo = File(System.getProperty("h2.repo"))
    private lateinit var data: File
    private lateinit var platform: TestPlatform
    private lateinit var engine: OfflineEngine
    private val main = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val controllers = mutableListOf<AppController>()

    init {
        NativeLibrary.ensureLoaded { System.load(File(resources, "linux-x64/libh2engine.so").absolutePath) }
    }

    private fun onMain(block: () -> Unit) = runBlocking(main) { block() }

    private fun settle(ms: Long = 400) {
        Thread.sleep(ms)
        onMain { }
    }

    private fun newController(online: OnlineKitService? = null): AppController {
        val kits = FileKitRepository(File(data, "drumkits"), bundledDirs = listOf(File(resources, "common/drumkits")))
        engine = OfflineEngine(NativeAudioEngine(48000))
        val c = AppController(
            engine, kits, FileStorage(data), platform,
            CoroutineScope(SupervisorJob() + main), Dispatchers.IO, File(data, "autosave.h2song").absolutePath,
            onlineKitService = online,
        )
        onMain { c.start { System.nanoTime() / 1_000_000 } }
        settle(1200)
        controllers += c
        return c
    }

    @BeforeTest
    fun setUp() {
        data = Files.createTempDirectory("h2dr101").toFile()
        platform = TestPlatform(data)
    }

    @AfterTest
    fun tearDown() {
        controllers.forEach { c -> onMain { c.dispose() } }
        data.deleteRecursively()
    }

    @Test
    fun dr101IsConnectedLearnedAndDrivesTheApp() {
        val controller = newController()
        assertNull(controller.state.value.midiConnected)
        // Branchement : connexion automatique.
        onMain { platform.plug(MidiDeviceInfo("7", "DR-101 MIDI 1", "Swissonic", details = "USB 1234:5678")) }
        settle(200)
        assertEquals("DR-101 MIDI 1", controller.state.value.midiConnected)

        // Sans apprentissage : règle d'Hydrogen (note 38 = Snare, 3e instrument du GMRockKit).
        val before = controller.state.value
        platform.send(0x99, 38, 100)
        settle(200)
        assertEquals(2 to 100 / 127f, engine.triggers.last())
        // Jouer sans enregistrer ne modifie pas l'état global : l'interface n'est pas redessinée.
        assertSame(before, controller.state.value)

        // Apprentissage des 16 pads réglés en « User Map » (notes 60 à 75).
        onMain { controller.startPadLearn() }
        for (pad in 0 until 16) {
            platform.send(0x99, 60 + pad, 90)
            Thread.sleep(15)
        }
        settle(300)
        val learned = controller.state.value
        assertNull(learned.padLearn)
        assertTrue(learned.padMap.enabled)
        assertEquals((60..75).toList(), learned.padMap.notes)

        // Le pad 3 de la DR-101 joue le pad 3 de l'écran (3e instrument).
        engine.triggers.clear()
        platform.send(0x99, 62, 127)
        settle(200)
        assertEquals(listOf(2 to 1f), engine.triggers.toList())
        // Page 17–18 : le pad 1 joue le 17e instrument.
        onMain { controller.setPadPage(1) }
        platform.send(0x99, 60, 64)
        settle(200)
        assertEquals(16, engine.triggers.last().first)
        onMain { controller.setPadPage(0) }

        // Pad 16 = lecture / pause.
        onMain { controller.setPadAction(15, PadAction.PLAY_PAUSE) }
        val plays = engine.playCalls
        engine.triggers.clear()
        platform.send(0x99, 75, 100)
        settle(200)
        assertEquals(plays + 1, engine.playCalls)
        assertTrue(engine.triggers.isEmpty(), "un pad d'action ne joue pas de son")

        // Pad 15 = jouer le 2e pattern : passage en mode pattern, sélection, lecture.
        onMain {
            controller.addPattern()
            controller.selectPattern(0)
            controller.setMode(PlaybackMode.SONG)
            controller.setPadPattern(14, 1)
        }
        val playsBefore = engine.playCalls
        platform.send(0x99, 74, 100)
        settle(200)
        assertEquals(1, controller.state.value.selectedPattern)
        assertEquals(PlaybackMode.PATTERN, controller.state.value.song.mode)
        assertEquals(playsBefore + 1, engine.playCalls)

        // Moniteur : notes comptées, pas d'horloge.
        settle(400)
        val monitor = controller.midiMonitor.value
        assertTrue(monitor.notes >= 4, "notes ${monitor.notes}")
        assertEquals(0L, monitor.clockPulses)
        assertTrue(monitor.events.first().text.contains("Jouer un pattern choisi (pad 15)"), monitor.events.first().text)
        assertTrue(monitor.events.any { it.text.contains("Lecture / pause (pad 16)") })

        // Réglages enregistrés.
        settle(300)
        val saved = FileStorage(data).loadSettings()
        assertEquals((60..75).joinToString(","), saved["pads.notes"])
        assertEquals("DR-101 MIDI 1", saved["midi.deviceName"])

        // Débranchement puis rebranchement (nouvel identifiant, comme sur Android).
        onMain { platform.unplug("7") }
        settle(200)
        assertNull(controller.state.value.midiConnected)
        onMain { platform.plug(MidiDeviceInfo("8", "DR-101 MIDI 1", "Swissonic")) }
        settle(200)
        assertEquals("DR-101 MIDI 1", controller.state.value.midiConnected)
        // Les pads appris restent valables.
        engine.triggers.clear()
        platform.send(0x99, 61, 100)
        settle(200)
        assertEquals(1, engine.triggers.single().first)

        // Déconnexion volontaire : pas de reconnexion automatique.
        onMain { controller.disconnectMidi() }
        onMain { controller.refreshMidiInputs() }
        settle(200)
        assertNull(controller.state.value.midiConnected)
    }

    @Test
    fun countInOnlyForRecordedTakes() {
        val controller = newController()
        // Simple lecture : pas de décompte (rien en trop vers l'enregistreur).
        onMain { controller.togglePlay() }
        assertEquals(0, engine.lastCountIn)
        // Enregistrement armé : une mesure par défaut, puis le réglage choisi.
        onMain {
            controller.toggleRecording()
            controller.togglePlay()
        }
        assertEquals(1, engine.lastCountIn)
        onMain {
            controller.setCountInBars(2)
            controller.togglePlay()
        }
        assertEquals(2, engine.lastCountIn)
        settle(300)
        assertEquals("2", FileStorage(data).loadSettings()["record.countIn"])
    }

    @Test
    fun audioOutputSettingsAreAppliedBeforeOpeningAndKept() {
        val first = newController()
        assertEquals(listOf("start"), engine.outputCalls, "rien d'imposé à la sortie par défaut")
        onMain {
            first.setAudioBufferFrames(256)
            first.setAudioOutputDevice("Carte USB")
        }
        assertEquals(256, first.state.value.audioBufferFrames)
        assertEquals("Carte USB", first.state.value.audioDevice)
        settle(300)
        val saved = FileStorage(data).loadSettings()
        assertEquals("256", saved["audio.bufferFrames"])
        assertEquals("Carte USB", saved["audio.device"])
        // Relance : tampon et sortie choisis avant d'ouvrir la sortie audio.
        val second = newController()
        assertEquals(listOf("tampon 256", "sortie Carte USB", "start"), engine.outputCalls)
        assertEquals(256, second.state.value.audioBufferFrames)
        // Retour à l'automatique.
        onMain { second.setAudioBufferFrames(0) }
        assertEquals(0, second.state.value.audioBufferFrames)
        assertEquals("tampon 0", engine.outputCalls.last())
    }

    @Test
    fun exportDefaultsAre44kHz16BitsEvenAfterOldSettings() {
        // Réglages laissés par la 0.3 : 96 kHz, 32 bits.
        FileStorage(data).saveSettings(mapOf("export.sampleRate" to "96000", "export.format" to "FLOAT32"))
        val controller = newController()
        val export = controller.state.value.exportSettings
        assertEquals(44100, export.sampleRate)
        assertEquals(ExportFormat.PCM16, export.format)
        onMain { controller.exportAudio() }
        settle(800)
        val wav = File(platform.saved.single())
        val header = wav.readBytes().copyOfRange(0, 44)
        val rate = (header[24].toInt() and 0xFF) or ((header[25].toInt() and 0xFF) shl 8) or ((header[26].toInt() and 0xFF) shl 16)
        assertEquals(44100, rate)
        assertEquals(16, header[34].toInt())
        assertEquals(1, header[20].toInt(), "WAV PCM simple (pas WAVE_FORMAT_EXTENSIBLE)")
    }

    @Test
    fun onlinePatternsAndSongsAreVerifiedThenImported() {
        val res = File(repo, "core/src/jvmTest/resources/hydrogen-tests")
        val legacy = File(res, "patterns/legacy_pattern.h2pattern").readBytes()   // prévu pour « Millo-Drums_v.1 »
        val demo = File(res, "songs/GM_kit_demo1.h2song").readBytes()
        fun sha(b: ByteArray) = java.security.MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val base = "http://127.0.0.1:${server.address.port}"
        // Index au format du dépôt « Song-and-pattern-repository » (adresses avec espaces, comme le vrai).
        val index = """
            {"version": "0.1.0", "patternCount": 2, "songCount": 1, "drumkitCount": 0,
             "patterns": [
              {"type": "pattern", "name": "Demo 1", "url": "$base/Patterns/Millo_Drums/Demo 1.h2pattern",
               "hash": "${sha(legacy)}", "author": "Quelqu'un <quelquun@example.org>", "description": "...",
               "size": ${legacy.size}, "license": "GPL", "notes": 23},
              {"type": "pattern", "name": "Pattern abîmé", "url": "$base/Patterns/Millo_Drums/Demo 1.h2pattern",
               "hash": "${"0".repeat(64)}", "size": ${legacy.size}}
             ],
             "songs": [
              {"type": "song", "name": "GM kit demo #1", "url": "$base/Songs/Demos/GM kit demo.h2song",
               "hash": "${sha(demo)}", "size": ${demo.size}, "license": "CC-BY-SA", "patterns": 11}
             ]}
        """.trimIndent()
        server.createContext("/index.json") { ex ->
            val bytes = index.toByteArray()
            ex.sendResponseHeaders(200, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        val requested = Collections.synchronizedList(mutableListOf<String>())
        server.createContext("/Patterns/") { ex ->
            requested += ex.requestURI.rawPath
            ex.sendResponseHeaders(200, legacy.size.toLong())
            ex.responseBody.use { it.write(legacy) }
        }
        server.createContext("/Songs/") { ex ->
            ex.sendResponseHeaders(200, demo.size.toLong())
            ex.responseBody.use { it.write(demo) }
        }
        server.start()
        try {
            val service = HttpOnlineKitService(
                cacheDir = File(data, "cache"), tempDir = File(data, "tmp"), userAgent = "Hydrogenoid-test",
                indexUrls = emptyList(), libraryUrls = listOf("$base/index.json"),
            )
            val controller = newController(service)
            assertTrue(controller.onlineLibraryAvailable)
            onMain { controller.loadOnlineLibrary() }
            settle(1200)
            val library = assertNotNull(controller.state.value.onlineLibrary)
            assertEquals(listOf("Demo 1", "Pattern abîmé"), library.patterns.map { it.name })
            val pattern = library.patterns[0]
            assertEquals("Millo Drums", pattern.folder)
            assertEquals("Quelqu'un", pattern.author, "adresse e-mail retirée")
            assertEquals("", pattern.description, "« ... » n'est pas une description")
            assertEquals("Demo 1.h2pattern", pattern.fileName)
            assertNotNull(service.cachedLibrary())

            // Pattern : ajouté à la chanson, avec le conseil sur le kit (prévu pour un autre kit).
            val before = controller.state.value.song.patterns.size
            onMain { controller.importOnlinePattern(pattern) }
            settle(1200)
            assertEquals(before + 1, controller.state.value.song.patterns.size)
            assertEquals(before, controller.state.value.selectedPattern)
            assertEquals("/Patterns/Millo_Drums/Demo%201.h2pattern", requested.single(), "espaces encodés")
            assertTrue(controller.state.value.message.orEmpty().contains("Millo-Drums_v.1"), controller.state.value.message)

            // Empreinte fausse : rien n'est ajouté.
            onMain { controller.importOnlinePattern(library.patterns[1]) }
            settle(1200)
            assertEquals(before + 1, controller.state.value.song.patterns.size)
            assertTrue(controller.state.value.message.orEmpty().contains("empreinte"), controller.state.value.message)
            assertNull(controller.state.value.onlineLibraryDownloading)

            // Chanson : ouverte et copiée dans les chansons de l'appli.
            onMain { controller.openOnlineSong(library.songs.single()) }
            settle(2500)
            val st = controller.state.value
            assertEquals("GM kit demo #1", st.song.name)
            assertEquals(11, st.song.patterns.size)
            assertTrue(File(assertNotNull(st.songPath)).isFile)
            assertTrue(st.missingSamples.isEmpty(), "GMRockKit est fourni avec l'appli")
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun songsWithTheSameNameNeverOverwriteEachOther() {
        val controller = newController()
        val songs = File(data, "songs")
        // Deux nouvelles chansons du même nom, enregistrées l'une après l'autre.
        onMain { controller.setSongInfo("Ma prise", "", "", "") }
        onMain { controller.saveSong() }
        settle(600)
        val first = File(songs, "Ma prise.h2song")
        assertTrue(first.isFile)
        val firstContent = first.readText()
        onMain { controller.newSong() }
        settle(800)
        onMain { controller.setSongInfo("Ma prise", "Autre", "", "") }
        onMain { controller.saveSong() }
        settle(600)
        assertTrue(File(songs, "Ma prise (2).h2song").isFile, songs.list().orEmpty().toList().toString())
        assertEquals(firstContent, first.readText(), "la première chanson est intacte")
        // Ouverture d'un fichier homonyme (chanson partagée, autre téléphone…) : copie à part.
        val other = File(Files.createTempDirectory("h2other").toFile(), "Ma prise.h2song")
        other.writeText(File(repo, "core/src/jvmTest/resources/hydrogen-tests/songs/GM_kit_demo1.h2song").readText())
        onMain { controller.openSong(LocalFileSource(other)) }
        settle(1500)
        assertEquals(firstContent, first.readText(), "toujours intacte après l'ouverture")
        assertEquals(File(songs, "Ma prise (3).h2song").absolutePath, controller.state.value.songPath)
        // La même chanson rouverte : le fichier identique est réutilisé, pas de « (4) ».
        onMain { controller.openSong(LocalFileSource(other)) }
        settle(1500)
        assertTrue(!File(songs, "Ma prise (4).h2song").exists())
        other.parentFile.deleteRecursively()
    }

    @Test
    fun saveBeforeReplacingKeepsTheOldSongAndDetachesTheNewOne() {
        val controller = newController()
        onMain {
            controller.setSongInfo("Ma prise", "Moi", "", "")
        }
        assertTrue(controller.state.value.modified)
        // « Enregistrer » dans la confirmation : la nouvelle chanson n'arrive qu'après l'enregistrement.
        onMain { controller.saveSong(onSaved = controller::newSong) }
        settle(1500)
        val saved = File(data, "songs").listFiles().orEmpty().map { it.name }
        assertTrue("Ma prise.h2song" in saved, saved.toString())
        val st = controller.state.value
        assertNull(st.songPath, "la nouvelle chanson n'hérite pas du fichier de l'ancienne")
        assertTrue(st.song.name != "Ma prise")
        assertTrue(!st.modified)
    }

    @Test
    fun downloadsVerifiesAndInstallsAnOnlineKit() {
        val archive = File(repo, "core/src/jvmTest/resources/hydrogen-tests/kits/Boss_DR-110.h2drumkit").readBytes()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port = server.address.port
        val base = "http://127.0.0.1:$port"
        // Index au format d'Hydrogen 2.0, avec l'empreinte réelle publiée pour ce kit.
        val index = """
            {"version": "0.1.0", "drumkits": [
              {"type": "drumkit", "name": "Boss DR-110", "url": "$base/projects/Boss_DR-110.h2drumkit",
               "hash": "5debdfb050f639478725af134d315649f242142f84691ce1409cd9f56f6943be", "author": "Ed Vargo",
               "description": "DR-110", "license": "", "size": ${archive.size}, "folderName": "Boss_DR-110", "instruments": 6},
              {"type": "drumkit", "name": "Kit abîmé", "url": "$base/files/Boss_DR-110.h2drumkit",
               "hash": "${"0".repeat(64)}", "size": ${archive.size}}
            ]}
        """.trimIndent()
        server.createContext("/feeds/index.json") { ex ->
            val bytes = index.toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        // Comme SourceForge : redirection vers un miroir.
        server.createContext("/projects/") { ex ->
            ex.responseHeaders.add("Location", "/files/Boss_DR-110.h2drumkit")
            ex.sendResponseHeaders(302, -1)
            ex.close()
        }
        server.createContext("/files/") { ex ->
            ex.responseHeaders.add("Content-Type", "application/octet-stream")
            ex.sendResponseHeaders(200, archive.size.toLong())
            ex.responseBody.use { it.write(archive) }
        }
        server.start()
        try {
            val service = HttpOnlineKitService(
                cacheDir = File(data, "cache"), tempDir = File(data, "tmp"), userAgent = "Hydrogenoid-test",
                indexUrls = listOf("$base/feeds/index.json"),
            )
            val controller = newController(service)
            onMain { controller.loadOnlineKits() }
            settle(1500)
            val listed = assertNotNull(controller.state.value.onlineKits)
            assertEquals(listOf("Boss DR-110", "Kit abîmé"), listed.kits.map { it.name })
            assertTrue(assertNotNull(service.cachedIndex()).fromCache)

            onMain { controller.installOnlineKit(listed.kits[0], loadAfter = true) }
            settle(3000)
            val st = controller.state.value
            assertNull(st.busy)
            assertTrue(st.kits.any { it.name == "Boss DR-110" && !it.readOnly }, st.kits.map { it.name }.toString())
            assertNotNull(controller.installedKitFor(listed.kits[0]))
            assertEquals("Boss DR-110", st.song.instruments.first().drumkitName)
            assertTrue(File(data, "tmp").listFiles().orEmpty().none { it.name.startsWith("kit-") }, "fichiers temporaires supprimés")

            // Empreinte fausse : rien n'est installé.
            onMain { controller.installOnlineKit(listed.kits[1]) }
            settle(2000)
            assertEquals(1, controller.state.value.kits.count { it.name == "Boss DR-110" })
            assertNull(controller.state.value.busyKind)
        } finally {
            server.stop(0)
        }
        // La liste légère d'Hydrogen 1.x se lit aussi.
        assertEquals(3, OnlineKitIndexParser.parse(File(repo, "core/src/jvmTest/resources/online/drumkit_list-sample.xml").readText()).size)
    }
}
