package org.hydrogenoid.desktop

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.hydrogenoid.core.HydrogenoidVersion
import org.hydrogenoid.core.app.AppController
import org.hydrogenoid.core.engine.NativeAudioEngine
import org.hydrogenoid.core.engine.NativeBridge
import org.hydrogenoid.core.engine.NativeLibrary
import org.hydrogenoid.core.io.FileKitRepository
import org.hydrogenoid.core.io.FileStorage
import org.hydrogenoid.core.io.HttpOnlineKitService
import org.hydrogenoid.core.log.Log
import org.hydrogenoid.core.log.LogLevel
import org.hydrogenoid.core.log.SessionLog
import org.hydrogenoid.ui.App
import java.io.File
import java.util.Locale
import javax.swing.JOptionPane

/** Dossiers de l'application sur le PC. */
object DesktopPaths {
    private val os = System.getProperty("os.name").lowercase()
    val isWindows = os.contains("win")
    private val home = File(System.getProperty("user.home"))

    val dataDir: File = when {
        isWindows -> File(System.getenv("APPDATA") ?: home.absolutePath, "Hydrogenoid")
        else -> File(System.getenv("XDG_DATA_HOME")?.takeIf { it.isNotBlank() } ?: File(home, ".local/share").absolutePath, "hydrogenoid")
    }.apply { mkdirs() }

    /** Ressources de l'application (kits fournis, bibliothèque native). */
    val resourcesDir: File? = System.getProperty("compose.application.resources.dir")?.let(::File)
        ?: System.getProperty("h2.resources")?.let { File(it, if (isWindows) "windows-x64" else "linux-x64") }

    /** Copie les chansons de démonstration dans les chansons de l'utilisateur (une seule fois). */
    fun installDemos(songsDir: File) {
        val marker = File(dataDir, ".demos-v1")
        if (marker.exists()) return
        val demos = listOfNotNull(
            resourcesDir?.let { File(it, "demos") },
            System.getProperty("h2.resources")?.let { File(it, "common/demos") },
        ).firstOrNull { it.isDirectory } ?: return
        songsDir.mkdirs()
        demos.listFiles { f -> f.extension == "h2song" }?.forEach { it.copyTo(File(songsDir, it.name), overwrite = false) }
        marker.writeText("1")
    }

    fun bundledKitDirs(): List<File> = listOfNotNull(
        resourcesDir?.let { File(it, "drumkits") },
        System.getProperty("h2.resources")?.let { File(it, "common/drumkits") },
    ).filter { it.isDirectory }

    /** Kits d'une installation d'Hydrogen sur ce PC (lecture seule). */
    fun hydrogenKitDirs(): List<File> = listOf(
        File(home, ".hydrogen/data/drumkits"),
        File(home, ".var/app/org.hydrogenmusic.Hydrogen/.hydrogen/data/drumkits"),
        File(home, ".var/app/org.hydrogenmusic.Hydrogen/data/hydrogen/data/drumkits"),
        File("/usr/share/hydrogen/data/drumkits"),
        File("/usr/local/share/hydrogen/data/drumkits"),
        File("/var/lib/flatpak/app/org.hydrogenmusic.Hydrogen/current/active/files/share/hydrogen/data/drumkits"),
        File(System.getenv("ProgramFiles") ?: "C:/Program Files", "Hydrogen/data/drumkits"),
    ).filter { it.isDirectory }

    /** Journaux de session : ~/.local/share/hydrogenoid/logs (Linux), %APPDATA%\Hydrogenoid\logs (Windows). */
    val logsDir: File get() = File(dataDir, "logs")

    fun loadNativeLibrary() {
        val name = if (isWindows) "h2engine.dll" else "libh2engine.so"
        val candidates = listOfNotNull(
            resourcesDir?.let { File(it, name) },
            System.getProperty("h2.native")?.let(::File),
        )
        val lib = candidates.firstOrNull { it.isFile }
        if (lib != null) System.load(lib.absolutePath) else System.loadLibrary("h2engine")
    }
}

fun main(args: Array<String>) {
    if (args.isNotEmpty() && args[0].startsWith("--")) {
        kotlin.system.exitProcess(Cli.run(args))
    }
    val log = startSessionLog()
    try {
        NativeLibrary.ensureLoaded { DesktopPaths.loadNativeLibrary() }
        Log.i("app", "Moteur natif chargé (version ${NativeBridge.nVersion()})")
    } catch (t: Throwable) {
        Log.e("app", "Le moteur audio n'a pas pu être chargé", t)
        log.close("moteur audio absent")
        JOptionPane.showMessageDialog(null, "Le moteur audio n'a pas pu être chargé :\n${t.message}", "Hydrogenoid", JOptionPane.ERROR_MESSAGE)
        return
    }
    val engine = NativeAudioEngine(48000, 256)
    val storage = FileStorage(DesktopPaths.dataDir)
    runCatching { DesktopPaths.installDemos(File(storage.songsDir)) }.onFailure { org.hydrogenoid.core.log.Log.w("app", "Démos non installées", it) }
    val kits = FileKitRepository(
        userKitsDir = File(DesktopPaths.dataDir, "drumkits"),
        readOnlyDirs = DesktopPaths.hydrogenKitDirs(),
        bundledDirs = DesktopPaths.bundledKitDirs(),
    )
    var created: AppController? = null
    // Une erreur imprévue dans une tâche de fond est consignée au lieu de fermer l'appli.
    val errors = CoroutineExceptionHandler { _, e -> created?.reportInternalError(e) ?: Log.e("app", "Erreur interne", e) }
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main + errors)
    val platform = DesktopPlatform()
    val online = HttpOnlineKitService(
        cacheDir = File(DesktopPaths.dataDir, "cache"), tempDir = File(storage.tempDir, "downloads"),
        userAgent = "Hydrogenoid/${HydrogenoidVersion.NAME} (${if (DesktopPaths.isWindows) "Windows" else "Linux"})",
    )
    val controller = AppController(
        engine, kits, storage, platform, scope, Dispatchers.IO,
        autosavePath = File(DesktopPaths.dataDir, "autosave.h2song").absolutePath,
        onlineKitService = online, logStore = log,
    )
    created = controller
    controller.start { System.nanoTime() / 1_000_000 }

    application {
        val state by controller.state.collectAsState()
        val windowState = rememberWindowState(size = DpSize(1280.dp, 820.dp))
        Window(
            onCloseRequest = {
                Log.i("app", "Fermeture de la fenêtre")
                controller.dispose()
                platform.stopWatching()
                log.close()
                exitApplication()
            },
            title = "Hydrogenoid — ${state.song.name}${if (state.modified) " *" else ""}",
            state = windowState,
            onKeyEvent = { e ->
                if (e.type != KeyEventType.KeyDown) return@Window false
                when {
                    e.key == Key.Spacebar -> { controller.togglePlay(); true }
                    e.isCtrlPressed && e.key == Key.Z -> { controller.undo(); true }
                    e.isCtrlPressed && e.key == Key.Y -> { controller.redo(); true }
                    e.isCtrlPressed && e.key == Key.S -> { controller.saveSong(); true }
                    else -> false
                }
            },
        ) {
            platform.window = window
            DisposableEffect(Unit) { onDispose { } }
            App(controller)
        }
    }
}

/**
 * Journal de session du PC. Les avertissements et erreurs sont aussi écrits sur
 * la sortie d'erreur ; tout le journal avec HYDROGENOID_LOG=console.
 */
private fun startSessionLog(): SessionLog {
    val rt = Runtime.getRuntime()
    val header = listOf(
        "Version : Hydrogenoid ${HydrogenoidVersion.NAME}",
        "Système : ${System.getProperty("os.name")} ${System.getProperty("os.version")} (${System.getProperty("os.arch")}), ${rt.availableProcessors()} cœurs",
        "Java : ${System.getProperty("java.vendor")} ${System.getProperty("java.version")}, mémoire max ${rt.maxMemory() / 1048576} Mo",
        "Dossier de données : ${DesktopPaths.dataDir}",
        "Langue : ${Locale.getDefault()}",
    )
    val console = System.getenv("HYDROGENOID_LOG") == "console"
    val log = SessionLog.start(DesktopPaths.logsDir, header) { level, tag, message, error ->
        if (console || level >= LogLevel.WARN) {
            System.err.println("[${level.label}] [$tag] $message")
            if (error != null && console) error.printStackTrace()
        }
    }
    Log.i("app", "Démarrage de Hydrogenoid ${HydrogenoidVersion.NAME} — ${System.getProperty("os.name")}, Java ${System.getProperty("java.version")}")
    log.previousSession?.let { prev ->
        if (!prev.endedCleanly) Log.w("app", "La session précédente (${prev.fileName}) s'est arrêtée brutalement ; dernière ligne : ${SessionLog.messageOf(prev.lastLine)}")
    }
    return log
}
