package org.hydrogenoid.app

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.AssetManager
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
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

/**
 * Le contrôleur vit le temps du processus : rotation et retour à l'appli
 * ne coupent pas la lecture.
 */
object Session {
    var controller: AppController? = null
    // Ne garde que le contexte de l'application ; l'activité y est rattachée puis détachée
    // (onDestroy) : pas de fuite, malgré l'avertissement de lint.
    @SuppressLint("StaticFieldLeak")
    var platform: AndroidPlatform? = null
    var log: SessionLog? = null

    fun get(context: Context): Pair<AppController, AndroidPlatform> {
        controller?.let { return it to platform!! }
        val app = context.applicationContext
        val audio = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val log = startLog(app, audio)
        NativeLibrary.ensureLoaded { System.loadLibrary("h2engine") }
        Log.i("app", "Moteur natif chargé (version ${NativeBridge.nVersion()})")
        val rate = audio.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull() ?: 48000
        val engine = NativeAudioEngine(rate)
        val bundled = BundledKits.install(app)
        val kits = FileKitRepository(File(app.filesDir, "drumkits"), bundledDirs = listOf(bundled))
        val storage = FileStorage(app.filesDir, app.cacheDir)
        runCatching { BundledKits.installDemos(app, File(storage.songsDir)) }.onFailure { org.hydrogenoid.core.log.Log.w("app", "Démos non installées", it) }
        val platform = AndroidPlatform(app)
        val online = HttpOnlineKitService(
            cacheDir = File(app.filesDir, "cache"), tempDir = File(app.cacheDir, "downloads"),
            userAgent = "Hydrogenoid/${HydrogenoidVersion.NAME} (Android)",
        )
        var created: AppController? = null
        // Une erreur imprévue dans une tâche de fond est consignée au lieu de fermer l'appli.
        val errors = CoroutineExceptionHandler { _, e -> created?.reportInternalError(e) ?: Log.e("app", "Erreur interne", e) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main + errors)
        val c = AppController(
            engine, kits, storage, platform, scope, Dispatchers.IO, File(app.filesDir, "autosave.h2song").absolutePath,
            onlineKitService = online, logStore = log,
        )
        created = c
        c.start { SystemClock.elapsedRealtime() }
        controller = c
        this.platform = platform
        return c to platform
    }

    /** Journal de session (fichiers dans files/logs, copie dans logcat sous « Hydrogenoid »). */
    private fun startLog(app: Context, audio: AudioManager): SessionLog {
        this.log?.let { return it }
        val pm = app.packageManager
        val activityManager = app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memory = ActivityManager.MemoryInfo().also { activityManager.getMemoryInfo(it) }
        val header = listOf(
            "Version : Hydrogenoid ${HydrogenoidVersion.NAME} (code ${BuildConfigInfo.versionCode(app)})",
            "Appareil : ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE}), Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), ${Build.SUPPORTED_ABIS.joinToString()}",
            "Mémoire : ${memory.totalMem / 1048576} Mo, ${activityManager.memoryClass} Mo par appli",
            "Audio : sortie ${audio.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)} Hz, ${audio.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER)} trames par tampon, " +
                "faible latence ${pm.hasSystemFeature(PackageManager.FEATURE_AUDIO_LOW_LATENCY)}, pro ${pm.hasSystemFeature(PackageManager.FEATURE_AUDIO_PRO)}",
            "MIDI : ${pm.hasSystemFeature(PackageManager.FEATURE_MIDI)}, hôte USB (OTG) : ${pm.hasSystemFeature(PackageManager.FEATURE_USB_HOST)}",
            "Langue : ${Locale.getDefault()}",
        )
        val priorities = mapOf(LogLevel.DEBUG to android.util.Log.DEBUG, LogLevel.INFO to android.util.Log.INFO, LogLevel.WARN to android.util.Log.WARN, LogLevel.ERROR to android.util.Log.ERROR)
        val log = SessionLog.start(File(app.filesDir, "logs"), header) { level, tag, message, error ->
            android.util.Log.println(priorities.getValue(level), "Hydrogenoid", "[$tag] $message" + (error?.let { "\n" + android.util.Log.getStackTraceString(it) } ?: ""))
        }
        Log.i("app", "Démarrage de Hydrogenoid ${HydrogenoidVersion.NAME} sur ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}")
        log.previousSession?.let { prev ->
            when {
                prev.endedCleanly -> {}
                prev.lastLine.contains("arrière-plan") -> Log.i("app", "La session précédente (${prev.fileName}) a été fermée par Android pendant que l'appli était en arrière-plan")
                else -> Log.w("app", "La session précédente (${prev.fileName}) s'est arrêtée brutalement ; dernière ligne : ${SessionLog.messageOf(prev.lastLine)}")
            }
        }
        this.log = log
        return log
    }

    fun release() {
        controller?.dispose()
        platform?.playbackChanged(false)
        controller = null
        platform = null
        log?.close()
        log = null
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val (controller, platform) = Session.get(this)
        platform.attach(this)
        setContent { App(controller) }
    }

    override fun onStart() {
        super.onStart()
        Session.controller?.onForeground()
    }

    /** Touches média (casque Bluetooth, clavier) : lecture / pause, arrêt. */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val controller = Session.controller ?: return super.onKeyDown(keyCode, event)
        val playing = controller.transport.value.playing
        val first = event.repeatCount == 0   // touche maintenue : une seule action
        return when (keyCode) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK -> { if (first) controller.togglePlay(); true }
            KeyEvent.KEYCODE_MEDIA_PLAY -> { if (first && !playing) controller.togglePlay(); true }
            KeyEvent.KEYCODE_MEDIA_PAUSE -> { if (first && playing) controller.togglePlay(); true }
            KeyEvent.KEYCODE_MEDIA_STOP -> { if (first) controller.stop(); true }
            else -> super.onKeyDown(keyCode, event)
        }
    }

    override fun onPause() {
        super.onPause()
        // Sauvegarde de sécurité si le système ferme l'appli en arrière-plan.
        Session.controller?.flushAutosave()
    }

    override fun onStop() {
        Session.controller?.onBackground()
        super.onStop()
    }

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // Niveaux d'Android : 5/10/15 = mémoire de plus en plus faible, appli visible ;
        // 20 = interface masquée ; 40/60/80 = appli en arrière-plan, de plus en plus près d'être fermée.
        when {
            level >= ComponentCallbacks2.TRIM_MEMORY_COMPLETE ->
                Log.w("app", "En arrière-plan : Android va bientôt fermer l'appli pour libérer de la mémoire (niveau $level)")
            level >= ComponentCallbacks2.TRIM_MEMORY_MODERATE ->
                Log.i("app", "En arrière-plan : mémoire du système sous tension (niveau $level)")
            level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN -> Log.d("app") { "Interface masquée (niveau mémoire $level)" }
            level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ->
                Log.w("app", "Mémoire faible alors que l'appli est utilisée (niveau $level)")
            else -> Log.d("app") { "Mémoire : niveau $level" }
        }
    }

    override fun onDestroy() {
        Session.platform?.detach()
        if (isFinishing) {
            Log.i("app", "Fermeture de l'appli par l'utilisateur")
            Session.release()
        }
        super.onDestroy()
    }
}

/** Copie les kits fournis (assets) vers le stockage interne : le moteur lit des fichiers. */
object BundledKits {
    private const val VERSION = "1"

    fun install(context: Context): File {
        val target = File(context.filesDir, "bundled-kits")
        val stamp = File(target, ".version")
        if (stamp.isFile && stamp.readText() == VERSION + BuildConfigInfo.versionCode(context)) return target
        target.deleteRecursively()
        copyAssets(context.assets, "drumkits", target)
        stamp.writeText(VERSION + BuildConfigInfo.versionCode(context))
        return target
    }

    /** Chansons de démonstration copiées une seule fois dans les chansons de l'appli. */
    fun installDemos(context: Context, songsDir: File) {
        val marker = File(context.filesDir, ".demos-v1")
        if (marker.exists()) return
        songsDir.mkdirs()
        for (name in context.assets.list("demos") ?: emptyArray()) {
            if (!name.endsWith(".h2song")) continue
            val target = File(songsDir, name)
            if (!target.exists()) context.assets.open("demos/$name").use { i -> target.outputStream().use { i.copyTo(it) } }
        }
        marker.writeText("1")
    }

    private fun copyAssets(assets: AssetManager, path: String, target: File) {
        val children = assets.list(path) ?: emptyArray()
        if (children.isEmpty()) {
            target.parentFile?.mkdirs()
            assets.open(path).use { input -> target.outputStream().use { input.copyTo(it) } }
            return
        }
        target.mkdirs()
        for (child in children) copyAssets(assets, "$path/$child", File(target, child))
    }
}

object BuildConfigInfo {
    @Suppress("DEPRECATION")
    fun versionCode(context: Context): String = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionCode.toString()
    }.getOrDefault("0")
}
