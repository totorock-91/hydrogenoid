package org.hydrogenoid.core.io

import org.hydrogenoid.core.app.ImportSource
import org.hydrogenoid.core.app.KitInfo
import org.hydrogenoid.core.app.KitRepository
import org.hydrogenoid.core.app.Storage
import org.hydrogenoid.core.format.DrumkitFormat
import org.hydrogenoid.core.model.Drumkit
import org.hydrogenoid.core.model.Instrument
import org.hydrogenoid.core.model.Layer
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.util.Properties

/** Fichier choisi par l'utilisateur, lu en flux (archives de kits volumineuses). */
class StreamSource(override val displayName: String, private val opener: () -> InputStream) : ImportSource {
    fun open(): InputStream = opener()
    override fun readBytes(): ByteArray = opener().use { it.readBytes() }
}

/** Dossier choisi par l'utilisateur : [copyInto] recopie son contenu dans le dossier fourni. */
class FolderSource(override val displayName: String, val copyInto: (File) -> Unit) : ImportSource {
    override fun readBytes(): ByteArray = throw UnsupportedOperationException("Un dossier n'a pas de contenu binaire")
}

/** Fichier local (PC). */
class LocalFileSource(val file: File) : ImportSource {
    override val displayName: String get() = file.name
    override fun readBytes(): ByteArray = file.readBytes()
}

/**
 * Kits installés dans [userKitsDir] (modifiables), plus des dossiers en lecture
 * seule : kits fournis avec l'application et, sur PC, ceux d'Hydrogen.
 */
class FileKitRepository(
    private val userKitsDir: File,
    private val readOnlyDirs: List<File> = emptyList(),
    private val bundledDirs: List<File> = emptyList(),
) : KitRepository {

    private var cache: List<KitInfo>? = null

    init {
        userKitsDir.mkdirs()
    }

    @Synchronized
    override fun list(): List<KitInfo> {
        val result = mutableListOf<KitInfo>()
        val seen = mutableSetOf<String>()
        fun scan(root: File, readOnly: Boolean, bundled: Boolean) {
            val dirs = root.listFiles()?.filter { it.isDirectory }?.sortedBy { it.name.lowercase() } ?: return
            for (dir in dirs) {
                val xml = File(dir, DRUMKIT_XML)
                if (!xml.isFile) continue
                val kit = runCatching { DrumkitFormat.parse(xml.readText(), dir.absolutePath) }.getOrNull() ?: continue
                if (!seen.add(kit.name)) continue   // le premier trouvé l'emporte (kits utilisateur d'abord)
                result += KitInfo(
                    name = kit.name, author = kit.author, license = kit.license, info = stripHtml(kit.info),
                    directory = dir.absolutePath, instrumentCount = kit.instruments.size,
                    readOnly = readOnly, bundled = bundled,
                )
            }
        }
        scan(userKitsDir, readOnly = false, bundled = false)
        bundledDirs.forEach { scan(it, readOnly = true, bundled = true) }
        readOnlyDirs.forEach { scan(it, readOnly = true, bundled = false) }
        cache = result
        return result
    }

    override fun load(directory: String): Drumkit {
        val dir = File(directory)
        return DrumkitFormat.parse(File(dir, DRUMKIT_XML).readText(), dir.absolutePath)
    }

    @Synchronized
    override fun findByName(name: String): KitInfo? {
        val kits = cache ?: list()
        return kits.firstOrNull { it.name == name } ?: kits.firstOrNull { it.name.equals(name, ignoreCase = true) }
    }

    @Synchronized
    override fun install(source: ImportSource): KitInfo {
        val staging = File(userKitsDir, ".import-${System.currentTimeMillis()}")
        try {
            staging.mkdirs()
            when (source) {
                is FolderSource -> source.copyInto(staging)
                is StreamSource -> source.open().use { KitArchives.extract(it, staging) }
                is LocalFileSource -> {
                    if (source.file.isDirectory) source.file.copyRecursively(staging, overwrite = true)
                    else source.file.inputStream().use { KitArchives.extract(it, staging) }
                }
                else -> ByteArrayInputStream(source.readBytes()).use { KitArchives.extract(it, staging) }
            }
            val kitDir = findKitDir(staging)
                ?: throw IllegalArgumentException("Aucun drumkit.xml trouvé dans « ${source.displayName} »")
            val kit = DrumkitFormat.parse(File(kitDir, DRUMKIT_XML).readText(), kitDir.absolutePath)
            val target = File(userKitsDir, safeName(kit.name))
            // Jamais de suppression hors du dossier des kits, quel que soit le nom lu dans l'archive.
            require(target.canonicalFile.parentFile == userKitsDir.canonicalFile) { "Nom de kit invalide : « ${kit.name} »" }
            if (target.exists()) target.deleteRecursively()
            if (!kitDir.renameTo(target)) {
                kitDir.copyRecursively(target, overwrite = true)
            }
            cache = null
            return KitInfo(
                name = kit.name, author = kit.author, license = kit.license, info = stripHtml(kit.info),
                directory = target.absolutePath, instrumentCount = kit.instruments.size, readOnly = false,
            )
        } finally {
            staging.deleteRecursively()
        }
    }

    @Synchronized
    override fun delete(kit: KitInfo): Boolean {
        if (kit.readOnly) return false
        val dir = File(kit.directory)
        if (dir.parentFile?.canonicalPath != userKitsDir.canonicalPath) return false
        cache = null
        return dir.deleteRecursively()
    }

    override fun exportH2Drumkit(kit: KitInfo, destinationPath: String) {
        File(destinationPath).outputStream().use { out ->
            KitArchives.createH2Drumkit(File(kit.directory), safeName(kit.name), out)
        }
    }

    override fun resolveSample(instrument: Instrument, layer: Layer, songPath: String?): String? {
        val name = layer.filename.trim()
        if (name.isEmpty()) return null
        val normalized = name.replace('\\', '/')
        val file = File(normalized)
        // 1. Chemin absolu existant.
        if (file.isAbsolute && file.isFile) return file.absolutePath
        // 2. Chemin relatif au fichier de chanson (« ./… »).
        if (songPath != null && (normalized.startsWith("./") || normalized.contains('/')) && !file.isAbsolute) {
            val candidate = File(File(songPath).parentFile, normalized.removePrefix("./"))
            if (candidate.isFile) return candidate.absolutePath
        }
        // 3. Dossier de kit indiqué par l'instrument.
        if (instrument.drumkitPath.isNotEmpty()) {
            val dir = File(instrument.drumkitPath).let { if (it.isFile) it.parentFile else it }
            val candidate = File(dir, normalized)
            if (candidate.isFile) return candidate.absolutePath
        }
        // 4. Kit installé du même nom.
        val byName = findByName(instrument.drumkitName)
        if (byName != null) {
            val candidate = File(byName.directory, normalized)
            if (candidate.isFile) return candidate.absolutePath
            val base = File(byName.directory, normalized.substringAfterLast('/'))
            if (base.isFile) return base.absolutePath
        }
        // 5. Chemin absolu d'un autre ordinateur : « …/<kit>/<échantillon> ».
        val segments = normalized.split('/').filter { it.isNotEmpty() }
        if (segments.size >= 2) {
            val kit = findByName(segments[segments.size - 2])
            if (kit != null) {
                val candidate = File(kit.directory, segments.last())
                if (candidate.isFile) return candidate.absolutePath
            }
        }
        return null
    }

    private fun findKitDir(root: File): File? {
        var level = listOf(root)
        repeat(4) {
            level.firstOrNull { File(it, DRUMKIT_XML).isFile }?.let { return it }
            level = level.flatMap { d -> d.listFiles()?.filter { it.isDirectory } ?: emptyList() }
        }
        return null
    }

    companion object {
        const val DRUMKIT_XML = "drumkit.xml"

        fun safeName(name: String): String = org.hydrogenoid.core.app.SafeNames.fileName(name, "kit")

        fun stripHtml(s: String): String {
            if (!s.contains('<')) return s.trim()
            return s.replace(Regex("(?s)<style.*?</style>"), "")
                .replace(Regex("<[^>]+>"), " ")
                .replace(Regex("[ \\t]+"), " ")
                .lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("p, li") }
                .joinToString("\n")
        }
    }
}

/** Stockage dans un dossier de données de l'application. */
class FileStorage(private val root: File, cacheDir: File? = null) : Storage {
    override val songsDir: String = File(root, "songs").apply { mkdirs() }.absolutePath
    override val exportsDir: String = File(root, "exports").apply { mkdirs() }.absolutePath
    override val tempDir: String = (cacheDir ?: File(root, "tmp")).apply { mkdirs() }.absolutePath
    private val settingsFile = File(root, "settings.properties")

    override fun readText(path: String): String = File(path).readText()
    override fun writeText(path: String, text: String) = atomicWrite(File(path)) { it.writeText(text) }
    override fun readBytes(path: String): ByteArray = File(path).readBytes()
    override fun writeBytes(path: String, bytes: ByteArray) = atomicWrite(File(path)) { it.writeBytes(bytes) }
    override fun exists(path: String): Boolean = File(path).exists()
    override fun delete(path: String): Boolean = File(path).let { if (it.isDirectory) it.deleteRecursively() else it.delete() }
    override fun mkdirs(path: String) { File(path).mkdirs() }

    override fun list(dir: String, extensions: Set<String>): List<String> =
        File(dir).listFiles()?.filter { it.isFile && it.extension.lowercase() in extensions }
            ?.sortedBy { it.name.lowercase() }?.map { it.absolutePath } ?: emptyList()

    override fun join(dir: String, name: String): String = File(dir, name).absolutePath
    override fun fileName(path: String): String = File(path).name

    override fun loadSettings(): Map<String, String> {
        if (!settingsFile.isFile) return emptyMap()
        val p = Properties()
        settingsFile.reader(Charsets.UTF_8).use { p.load(it) }
        return p.stringPropertyNames().associateWith { p.getProperty(it) }
    }

    override fun saveSettings(values: Map<String, String>) {
        val p = Properties()
        values.forEach { (k, v) -> p.setProperty(k, v) }
        atomicWrite(settingsFile) { f -> f.writer(Charsets.UTF_8).use { p.store(it, "Hydrogenoid") } }
    }

    /**
     * Écrit dans un fichier temporaire unique puis le renomme : jamais de fichier à moitié écrit.
     * Les écritures d'un même fichier passent l'une après l'autre : deux réglages changés coup sur
     * coup écrivaient avant dans le même temporaire, et la seconde écriture pouvait effacer le fichier.
     */
    private fun atomicWrite(target: File, write: (File) -> Unit) {
        val dir = target.absoluteFile.parentFile
        dir?.mkdirs()
        synchronized(writeLocks.computeIfAbsent(target.absolutePath) { Any() }) {
            val tmp = File.createTempFile(".${target.name}.", ".tmp", dir)
            try {
                write(tmp)
                if (!tmp.renameTo(target)) {
                    // Windows : renameTo ne remplace pas un fichier existant.
                    target.delete()
                    if (!tmp.renameTo(target)) tmp.copyTo(target, overwrite = true)
                }
            } finally {
                tmp.delete()   // sans effet après un renommage réussi
            }
        }
    }
}

/** Un verrou par fichier écrit (chemin absolu), partagé par toutes les instances. */
private val writeLocks = java.util.concurrent.ConcurrentHashMap<String, Any>()
