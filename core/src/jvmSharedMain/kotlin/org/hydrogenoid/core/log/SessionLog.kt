package org.hydrogenoid.core.log

import org.hydrogenoid.core.bestEffort
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.io.Writer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Journal de session : un fichier texte par lancement de l'application
 * (`session-AAAAMMJJ-HHMMSS-mmm.log`), les [keepSessions] derniers sont conservés.
 *
 * Format d'une ligne : `date heure.ms  +secondes  NIVEAU  étiquette  message`,
 * suivie le cas échéant de la pile d'appels indentée. La dernière ligne d'une
 * session fermée proprement contient [END_MARKER] : à son absence, la session
 * suivante signale un arrêt brutal (plantage, appli tuée par le système).
 */
class SessionLog private constructor(
    private val dir: File,
    private val keepSessions: Int,
    private val maxFileBytes: Long,
    /** Copie de chaque message (logcat sur Android, console sur PC). */
    private val mirror: ((LogLevel, String, String, Throwable?) -> Unit)?,
) : LogBackend, SessionLogStore {

    private val lock = Any()
    private val startNs = System.nanoTime()
    private val lineDate = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.ROOT)
    private val shortTime = SimpleDateFormat("HH:mm:ss", Locale.ROOT)
    private val ring = ArrayDeque<LogEntry>()
    private var writer: Writer? = null
    private var written = 0L
    private var full = false
    private var closed = false
    private val _revision = MutableStateFlow(0L)

    override val revision: StateFlow<Long> = _revision.asStateFlow()

    @Volatile
    override var verbose: Boolean = false

    override var currentFile: String? = null
        private set

    /** Diagnostic sur la session précédente, calculé au démarrage. */
    var previousSession: PreviousSession? = null
        private set

    class PreviousSession(val fileName: String, val endedCleanly: Boolean, val lastLine: String)

    private fun open(header: List<String>) {
        dir.mkdirs()
        val previous = sessionFilesInternal().lastOrNull()
        if (previous != null) {
            val last = runCatching { lastLine(previous) }.getOrDefault("")
            previousSession = PreviousSession(previous.name, last.contains(END_MARKER), last)
        }
        // Horodatage à la milliseconde : l'ordre alphabétique des fichiers est l'ordre chronologique.
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.ROOT).format(Date())
        var file = File(dir, "$FILE_PREFIX$stamp.log")
        var suffix = 'b'
        while (file.exists() && suffix <= 'z') file = File(dir, "$FILE_PREFIX$stamp${suffix++}.log")
        bestEffort {
            writer = OutputStreamWriter(FileOutputStream(file, true), Charsets.UTF_8)
            currentFile = file.absolutePath
            val text = buildString {
                append("# Hydrogenoid — journal de session\n")
                append("# Début : ").append(lineDate.format(Date())).append(" (").append(java.util.TimeZone.getDefault().id).append(")\n")
                for (h in header) append("# ").append(h.replace("\n", " ")).append('\n')
                append("# Colonnes : date heure, secondes depuis le lancement, niveau, étiquette, message\n")
            }
            writer?.write(text)
            writer?.flush()
            written = text.length.toLong()
        }
        // Rotation : on garde les sessions les plus récentes.
        val files = sessionFilesInternal()
        if (files.size > keepSessions) files.take(files.size - keepSessions).forEach { it.delete() }
    }

    override fun write(level: LogLevel, tag: String, message: String, error: Throwable?) {
        if (level == LogLevel.DEBUG && !verbose) return
        val entry = LogEntry(System.currentTimeMillis(), level, tag, message, error?.stackTraceToString())
        synchronized(lock) {
            ring.addLast(entry)
            if (ring.size > RING_SIZE) ring.removeFirst()
            appendToFile(entry)
        }
        _revision.update { it + 1 }
        mirror?.let { bestEffort { it(level, tag, message, error) } }
    }

    private fun appendToFile(entry: LogEntry) {
        val w = writer ?: return
        if (closed || full) return
        val line = buildString {
            append(lineDate.format(Date(entry.timeMs)))
            val elapsed = (System.nanoTime() - startNs) / 1_000_000
            append("  +").append(elapsed / 1000).append('.').append((elapsed % 1000).toString().padStart(3, '0')).append('s')
            append("  ").append(entry.level.label.padEnd(9))
            append("  ").append(entry.tag.padEnd(12))
            append("  ").append(entry.message.replace("\n", "\n    "))
            append('\n')
            entry.details?.let { d -> d.trimEnd().lines().forEach { append("    ").append(it).append('\n') } }
        }
        bestEffort {
            if (written + line.length > maxFileBytes) {
                w.write("# Journal plein (${maxFileBytes / 1024} Kio) : les messages suivants ne sont plus écrits dans ce fichier.\n")
                w.flush()
                full = true
                return
            }
            w.write(line)
            // Écriture immédiate : le journal doit survivre à un plantage.
            w.flush()
            written += line.length
        }
    }

    override fun recent(max: Int): List<LogEntry> = synchronized(lock) {
        if (ring.size <= max) ring.toList() else ring.toList().takeLast(max)
    }

    override fun sessionFiles(): List<String> = sessionFilesInternal().map { it.absolutePath }

    private fun sessionFilesInternal(): List<File> =
        dir.listFiles { f -> f.isFile && f.name.startsWith(FILE_PREFIX) && f.name.endsWith(".log") }
            ?.sortedBy { it.name } ?: emptyList()

    override fun exportTo(path: String, sessions: Int) {
        flush()
        val files = sessionFilesInternal().takeLast(sessions.coerceAtLeast(1))
        File(path).bufferedWriter(Charsets.UTF_8).use { out ->
            out.write("Hydrogenoid — journaux de session (${files.size}), exportés le ${lineDate.format(Date())}\n\n")
            for (f in files) {
                out.write("========== ${f.name} ==========\n")
                f.bufferedReader(Charsets.UTF_8).use { it.copyTo(out) }
                out.write("\n")
            }
        }
    }

    /** Ligne compacte pour l'écran (le niveau est rendu par la couleur, rappelé s'il s'agit d'un problème). */
    override fun format(entry: LogEntry): String {
        val time = synchronized(lock) { shortTime.format(Date(entry.timeMs)) }
        val level = if (entry.level >= LogLevel.WARN) "${entry.level.label} · " else ""
        return "$time  ${entry.tag} · $level${entry.message}"
    }

    override fun flush() {
        synchronized(lock) { bestEffort { writer?.flush() } }
    }

    /** Ferme la session ; [reason] est écrit avec le marqueur de fin propre. */
    fun close(reason: String = "fermeture normale") {
        write(LogLevel.INFO, "app", "$END_MARKER ($reason)", null)
        synchronized(lock) {
            closed = true
            bestEffort { writer?.close() }
            writer = null
        }
        if (Log.backend === this) Log.backend = null
    }

    /**
     * Consigne les exceptions non interceptées (pile d'appels comprise) avant de
     * laisser faire le gestionnaire précédent (fermeture de l'appli).
     */
    fun installCrashHandler() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            bestEffort {
                write(LogLevel.ERROR, "crash", "Plantage : exception non interceptée dans le fil « ${thread.name} »", error)
                flush()
            }
            previous?.uncaughtException(thread, error)
        }
    }

    companion object {
        const val FILE_PREFIX = "session-"
        const val END_MARKER = "Fin de session"
        private const val RING_SIZE = 2000

        /**
         * Ouvre le journal de cette session dans [dir], l'active comme destination
         * de [Log] et installe la capture des plantages.
         */
        fun start(
            dir: File,
            header: List<String>,
            keepSessions: Int = 15,
            maxFileBytes: Long = 2L * 1024 * 1024,
            mirror: ((LogLevel, String, String, Throwable?) -> Unit)? = null,
        ): SessionLog {
            val log = SessionLog(dir, keepSessions, maxFileBytes, mirror)
            log.open(header)
            log.installCrashHandler()
            Log.backend = log
            return log
        }

        private fun lastLine(file: File): String {
            val length = file.length()
            if (length == 0L) return ""
            java.io.RandomAccessFile(file, "r").use { raf ->
                val size = minOf(length, 8192L).toInt()
                raf.seek(length - size)
                val bytes = ByteArray(size)
                raf.readFully(bytes)
                return String(bytes, Charsets.UTF_8).trimEnd().lines().lastOrNull { it.isNotBlank() && !it.startsWith("    ") } ?: ""
            }
        }

        /** Message (sans date ni niveau) d'une ligne de journal, pour l'afficher. */
        fun messageOf(line: String): String = line.split(Regex(" {2,}"), limit = 5).lastOrNull()?.trim() ?: line
    }
}
