package org.hydrogenoid.desktop

import org.hydrogenoid.core.bestEffort
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.hydrogenoid.core.app.DocumentKind
import org.hydrogenoid.core.app.ImportSource
import org.hydrogenoid.core.app.MidiDeviceInfo
import org.hydrogenoid.core.app.PlatformServices
import org.hydrogenoid.core.io.LocalFileSource
import org.hydrogenoid.core.log.Log
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import javax.sound.midi.MidiDevice
import javax.sound.midi.MidiMessage
import javax.sound.midi.MidiSystem
import javax.sound.midi.Receiver
import javax.sound.midi.Sequencer
import javax.sound.midi.ShortMessage
import javax.sound.midi.Synthesizer
import javax.swing.JFileChooser

/** Services du PC : sélecteurs de fichiers AWT/Swing, MIDI par Java Sound. */
class DesktopPlatform : PlatformServices {
    var window: Frame? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val openDevices = mutableListOf<MidiDevice>()
    private var lastDir: String? = null

    override val platformName: String = if (DesktopPaths.isWindows) "Windows" else System.getProperty("os.name")
    override val isMobile: Boolean = false

    private fun filterFor(kind: DocumentKind): (String) -> Boolean = when (kind) {
        DocumentKind.SONG -> { n -> n.endsWith(".h2song", true) }
        DocumentKind.PATTERN -> { n -> n.endsWith(".h2pattern", true) }
        DocumentKind.MIDI -> { n -> n.endsWith(".mid", true) || n.endsWith(".midi", true) || n.endsWith(".kar", true) }
        DocumentKind.KIT -> { n -> n.endsWith(".h2drumkit", true) || n.endsWith(".zip", true) || n.endsWith(".tar", true) || n.endsWith(".tar.gz", true) }
        DocumentKind.WAV -> { n -> n.endsWith(".wav", true) }
        DocumentKind.LOG -> { n -> n.endsWith(".txt", true) || n.endsWith(".log", true) }
    }

    override fun openDocument(kind: DocumentKind, onResult: (ImportSource?) -> Unit) {
        val dialog = FileDialog(window, "Ouvrir — ${kind.label}", FileDialog.LOAD)
        lastDir?.let { dialog.directory = it }
        val accept = filterFor(kind)
        dialog.setFilenameFilter { _, name -> accept(name) }
        dialog.isVisible = true
        val file = dialog.file?.let { File(dialog.directory, it) }
        if (file != null) lastDir = file.parent
        onResult(file?.takeIf { it.isFile }?.let { LocalFileSource(it) })
    }

    override fun openKitFolder(onResult: (ImportSource?) -> Unit) {
        val chooser = JFileChooser(lastDir).apply {
            fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
            dialogTitle = "Dossier du kit (contenant drumkit.xml)"
        }
        val result = chooser.showOpenDialog(window)
        val dir = chooser.selectedFile
        if (result == JFileChooser.APPROVE_OPTION && dir != null && dir.isDirectory) {
            lastDir = dir.parent
            onResult(LocalFileSource(dir))
        } else {
            onResult(null)
        }
    }

    override fun saveDocument(kind: DocumentKind, suggestedName: String, produce: suspend (String) -> Boolean, onDone: (String?) -> Unit) {
        val dialog = FileDialog(window, "Enregistrer — ${kind.label}", FileDialog.SAVE)
        dialog.directory = lastDir ?: System.getProperty("user.home")
        dialog.file = suggestedName
        dialog.isVisible = true
        val name = dialog.file ?: return onDone(null)
        var file = File(dialog.directory, name)
        if (!file.name.contains('.')) file = File(file.parentFile, "${file.name}.${kind.extension}")
        lastDir = file.parent
        scope.launch {
            val ok = runCatching { produce(file.absolutePath) }.getOrDefault(false)
            onDone(if (ok) file.absolutePath else null)
        }
    }

    // ------------------------------------------------------------------ MIDI

    /** Identifiant stable d'une entrée (indépendant de l'ordre des appareils). */
    private fun idOf(info: javax.sound.midi.MidiDevice.Info) = "${info.name}|${info.description}|${info.vendor}"

    private fun inputDevices(): List<Pair<javax.sound.midi.MidiDevice.Info, MidiDevice>> =
        MidiSystem.getMidiDeviceInfo().mapNotNull { info ->
            val device = runCatching { MidiSystem.getMidiDevice(info) }.getOrNull() ?: return@mapNotNull null
            if (device is Sequencer || device is Synthesizer) return@mapNotNull null
            if (device.maxTransmitters == 0) return@mapNotNull null
            info to device
        }

    override fun midiInputs(): List<MidiDeviceInfo> = runCatching {
        inputDevices().map { (info, _) ->
            MidiDeviceInfo(
                id = idOf(info), name = info.name, manufacturer = info.vendor ?: "",
                details = "Java Sound : « ${info.description} », version ${info.version}",
            )
        }
    }.getOrElse {
        Log.w("midi", "Liste des entrées MIDI illisible", it)
        emptyList()
    }

    @Volatile private var watcher: Thread? = null

    /**
     * Java Sound ne prévient pas des branchements : la liste des appareils est
     * relue toutes les deux secondes (noms seulement, sans ouvrir les appareils).
     */
    override fun watchMidiDevices(onChange: () -> Unit) {
        stopWatching()
        val thread = Thread({
            var last = runCatching { MidiSystem.getMidiDeviceInfo().map { idOf(it) } }.getOrDefault(emptyList())
            while (!Thread.currentThread().isInterrupted) {
                try {
                    Thread.sleep(2000)
                } catch (_: InterruptedException) {
                    break
                }
                val now = runCatching { MidiSystem.getMidiDeviceInfo().map { idOf(it) } }.getOrDefault(last)
                if (now != last) {
                    last = now
                    scope.launch { onChange() }
                }
            }
        }, "hydrogenoid-midi-watch")
        thread.isDaemon = true
        thread.start()
        watcher = thread
    }

    fun stopWatching() {
        watcher?.interrupt()
        watcher = null
    }

    override fun openMidiInput(id: String, onMessage: (Int, Int, Int, Long) -> Unit): Boolean {
        closeMidiInputs()
        val device = inputDevices().firstOrNull { (info, _) -> idOf(info) == id }?.second ?: return false
        return runCatching {
            device.open()
            device.transmitter.receiver = object : Receiver {
                override fun send(message: MidiMessage, timeStamp: Long) {
                    if (message !is ShortMessage) return
                    // Horodatage dans l'horloge monotone du moteur (identique sous Linux) ;
                    // sous Windows, 0 = « maintenant ».
                    val ts = if (DesktopPaths.isWindows) 0L else System.nanoTime()
                    onMessage(message.status, message.data1, message.data2, ts)
                }
                override fun close() {}
            }
            openDevices += device
            Log.i("midi", "Entrée Java Sound ouverte : « ${device.deviceInfo.name} »")
            true
        }.getOrElse {
            Log.w("midi", "Ouverture de l'entrée MIDI impossible", it)
            false
        }
    }

    override fun closeMidiInputs() {
        openDevices.forEach { bestEffort { it.close() } }
        openDevices.clear()
    }
}
