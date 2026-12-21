package org.hydrogenoid.desktop

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import org.hydrogenoid.core.app.AppController
import org.hydrogenoid.core.app.DocumentKind
import org.hydrogenoid.core.app.ImportSource
import org.hydrogenoid.core.app.MidiDeviceInfo
import org.hydrogenoid.core.app.OnlineKit
import org.hydrogenoid.core.app.OnlineLibraryService
import org.hydrogenoid.core.app.OnlineLibraryParser
import org.hydrogenoid.core.app.OnlineLibraryItem
import org.hydrogenoid.core.app.OnlineLibrary
import org.hydrogenoid.core.app.OnlineKitIndex
import org.hydrogenoid.core.app.OnlineKitIndexParser
import org.hydrogenoid.core.app.OnlineKitService
import org.hydrogenoid.core.app.PadAction
import org.hydrogenoid.core.app.PlatformServices
import org.hydrogenoid.core.engine.AudioEngine
import org.hydrogenoid.core.engine.NativeAudioEngine
import org.hydrogenoid.core.engine.NativeLibrary
import org.hydrogenoid.core.io.FileKitRepository
import org.hydrogenoid.core.io.FileStorage
import org.hydrogenoid.core.log.Log
import org.hydrogenoid.core.log.SessionLog
import org.hydrogenoid.ui.App
import org.hydrogenoid.ui.HydrogenoidTheme
import org.hydrogenoid.ui.AppDialog
import org.hydrogenoid.ui.Screen
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import java.util.concurrent.Executors
import kotlin.test.Test

/** Moteur natif sans périphérique audio (rendu d'écrans hors ligne). */
private class SilentEngine(private val inner: NativeAudioEngine) : AudioEngine by inner {
    override val isRunning: Boolean get() = true
    override fun start(): Boolean = true
    override fun description(): String = "test (sans sortie audio)"
}

private object NoPlatform : PlatformServices {
    var receiver: ((Int, Int, Int, Long) -> Unit)? = null
    override val platformName = "Test"
    override var isMobile = false   // vrai le temps des captures « téléphone » des Préférences
    override fun openDocument(kind: DocumentKind, onResult: (ImportSource?) -> Unit) = onResult(null)
    override fun openKitFolder(onResult: (ImportSource?) -> Unit) = onResult(null)
    override fun saveDocument(kind: DocumentKind, suggestedName: String, produce: suspend (String) -> Boolean, onDone: (String?) -> Unit) = onDone(null)
    override fun midiInputs(): List<MidiDeviceInfo> = listOf(MidiDeviceInfo("1", "DR-101 MIDI 1", "Swissonic"))
    override fun openMidiInput(id: String, onMessage: (Int, Int, Int, Long) -> Unit): Boolean {
        receiver = onMessage
        return true
    }
    override fun closeMidiInputs() {}
}

/** Liste de kits en ligne tirée d'un extrait de l'index d'Hydrogen (pas de réseau). */
private class SampleOnlineKits(private val text: String, private val libraryText: String) : OnlineKitService, OnlineLibraryService {
    override fun fetchIndex() = OnlineKitIndex(OnlineKitIndexParser.parse(text), "http://hydrogen-music.org/feeds/index.json", 0)
    override fun cachedIndex(): OnlineKitIndex? = null
    override fun download(kit: OnlineKit, progress: (Long, Long) -> Unit): ImportSource = error("pas de réseau")
    override fun cancel() {}
    override fun cleanup(source: ImportSource) {}
    override fun fetchLibrary(): OnlineLibrary {
        val (patterns, songs) = OnlineLibraryParser.parse(libraryText)
        return OnlineLibrary(patterns, songs, "https://raw.githubusercontent.com/…/index.json", 0)
    }
    override fun cachedLibrary(): OnlineLibrary? = null
    override fun downloadItem(item: OnlineLibraryItem): ByteArray = error("pas de réseau")
}

/**
 * Rend l'interface en PNG (téléphone portrait/paysage, PC) pour vérifier la mise
 * en page sans écran. Activé seulement si -Dh2.screenshots=<dossier>.
 */
class ScreenshotTool {
    @Test
    fun renderScreens() {
        val out = System.getProperty("h2.screenshots")?.takeIf { it.isNotBlank() }?.let(::File) ?: return
        out.mkdirs()
        val resources = File(System.getProperty("h2.resources"))
        val repo = File(System.getProperty("h2.repo"))
        NativeLibrary.ensureLoaded { System.load(File(resources, "linux-x64/libh2engine.so").absolutePath) }
        val data = Files.createTempDirectory("h2shots").toFile()
        val main = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        val scope = CoroutineScope(SupervisorJob() + main)
        val kits = FileKitRepository(File(data, "drumkits"), bundledDirs = listOf(File(resources, "common/drumkits")))
        val log = SessionLog.start(File(data, "logs"), listOf("Version : captures d'écran"))
        val online = SampleOnlineKits(
            File(repo, "core/src/jvmTest/resources/online/index-sample.json").readText(),
            File(repo, "core/src/jvmTest/resources/online/library-sample.json").readText(),
        )
        val controller = AppController(
            SilentEngine(NativeAudioEngine(48000)), kits, FileStorage(data), NoPlatform, scope, Dispatchers.IO,
            File(data, "autosave.h2song").absolutePath, onlineKitService = online, logStore = log,
        )
        runBlocking(main) { controller.start { System.nanoTime() / 1_000_000 } }
        Thread.sleep(1500)
        val demo = File(repo, "core/src/jvmTest/resources/hydrogen-tests/songs/GM_kit_demo1.h2song")
        runBlocking(main) { controller.openSongFile(demo.absolutePath) }
        Thread.sleep(2000)
        runBlocking(main) {
            controller.selectPattern(2)
            controller.selectInstrument(2)
            controller.setCompressor(0, controller.state.value.song.instruments[0].compressor.copy(enabled = true))
        }
        Thread.sleep(300)
        // DR-101 simulée : apprentissage des 16 pads (« User Map » 60 à 75), deux pads d'action, quelques frappes.
        runBlocking(main) { controller.startPadLearn() }
        for (pad in 0 until 16) {
            NoPlatform.receiver?.invoke(0x99, 60 + pad, 100, System.nanoTime())
            Thread.sleep(20)
        }
        Thread.sleep(300)
        runBlocking(main) {
            controller.setPadAction(12, PadAction.RECORD)
            controller.setPadAction(15, PadAction.PLAY_PAUSE)
            controller.loadOnlineKits()
            controller.loadOnlineLibrary()
            // Nom de sortie long, comme ceux des cartes graphiques : vérifie les points de suspension des Préférences.
            controller.setAudioOutputDevice("Contrôleur audio HDMI/DisplayPort, sortie numérique stéréo (HDMI 2)")
        }
        for (note in listOf(60, 62, 61, 66)) {
            NoPlatform.receiver?.invoke(0x99, note, 70 + note - 60, System.nanoTime())
            Thread.sleep(30)
        }
        Log.w("audio", "Exemple : décrochages audio (xruns) +2 (total 2)")
        Thread.sleep(600)

        data class Shot(val name: String, val wDp: Int, val hDp: Int, val screen: Screen, val dialog: AppDialog? = null, val mobile: Boolean = false)
        val shots = listOf(
            Shot("phone-portrait-pattern", 393, 873, Screen.PATTERN),
            Shot("phone-portrait-song", 393, 873, Screen.SONG),
            Shot("phone-portrait-pads", 393, 873, Screen.PADS),
            Shot("phone-portrait-mixer", 393, 873, Screen.MIXER),
            Shot("phone-portrait-kit", 393, 873, Screen.KIT),
            Shot("phone-landscape-pattern", 873, 393, Screen.PATTERN),
            Shot("phone-landscape-mixer", 873, 393, Screen.MIXER),
            Shot("phone-portrait-export", 393, 873, Screen.PATTERN, AppDialog.EXPORT_AUDIO),
            Shot("phone-portrait-midi", 393, 873, Screen.PATTERN, AppDialog.MIDI),
            Shot("phone-portrait-padmap", 393, 873, Screen.PADS, AppDialog.PAD_MAP),
            Shot("phone-portrait-journal", 393, 873, Screen.PATTERN, AppDialog.JOURNAL),
            Shot("phone-portrait-online-kits", 393, 873, Screen.KIT, AppDialog.ONLINE_KITS),
            Shot("phone-portrait-preferences", 393, 873, Screen.PATTERN, AppDialog.PREFERENCES, mobile = true),
            Shot("phone-portrait-online-library", 393, 873, Screen.PATTERN, AppDialog.ONLINE_LIBRARY),
            Shot("phone-landscape-pads", 873, 393, Screen.PADS),
            Shot("phone-narrow-pattern", 320, 640, Screen.PATTERN),
            Shot("desktop-pads", 1280, 820, Screen.PADS),
            Shot("desktop-pattern", 1280, 820, Screen.PATTERN),
            Shot("desktop-mixer", 1280, 820, Screen.MIXER),
            Shot("desktop-kit", 1280, 820, Screen.KIT),
            Shot("desktop-preferences", 1280, 820, Screen.PATTERN, AppDialog.PREFERENCES),
        )
        val density = 1.5f
        for (s in shots) {
            NoPlatform.isMobile = s.mobile
            ImageComposeScene((s.wDp * density).toInt(), (s.hDp * density).toInt(), Density(density)) {
                App(controller, initialScreen = s.screen, initialDialog = s.dialog)
            }.use { scene ->
                scene.render(0)
                Thread.sleep(150)
                val image = scene.render(500_000_000)
                val png = image.encodeToData(EncodedImageFormat.PNG) ?: error("encodage PNG")
                File(out, "${s.name}.png").writeBytes(png.bytes)
            }
        }
        // Éditeur d'échantillons : caisse claire du kit de démo, bouclée, avec une enveloppe de volume.
        runBlocking(main) {
            val inst = controller.state.value.song.instruments.indexOfFirst { it.name.contains("Snare", ignoreCase = true) }.coerceAtLeast(0)
            val layers = controller.state.value.song.instruments[inst].components[0].layers
            controller.setLayerEdit(
                inst, 0, layers.lastIndex,
                org.hydrogenoid.core.model.SampleEdit(
                    startFrame = 0, loopFrame = 9000, endFrame = 22000, loops = 2, mode = "pingpong",
                    volumeEnvelope = listOf(0 to 0, 300 to 12, 841 to 91),
                ),
            )
            controller.selectInstrument(inst)
        }
        Thread.sleep(800)
        for ((name, w, h) in listOf(Triple("phone-portrait-sample-editor", 393, 873), Triple("desktop-sample-editor", 1280, 820))) {
            val st = controller.state.value
            val inst = st.selectedInstrument
            val layer = st.song.instruments[inst].components[0].layers.lastIndex
            ImageComposeScene((w * density).toInt(), (h * density).toInt(), Density(density)) {
                HydrogenoidTheme { org.hydrogenoid.ui.SampleEditorDialog(controller, st, inst, 0, layer) {} }
            }.use { scene ->
                // Formes d'onde calculées en arrière-plan : plusieurs passes.
                var t = 0L
                repeat(6) {
                    scene.render(t)
                    Thread.sleep(250)
                    t += 300_000_000
                }
                val png = scene.render(t).encodeToData(EncodedImageFormat.PNG) ?: error("encodage PNG")
                File(out, "$name.png").writeBytes(png.bytes)
            }
        }
        runBlocking(main) { controller.dispose() }
        log.close()
        main.close()
    }
}
