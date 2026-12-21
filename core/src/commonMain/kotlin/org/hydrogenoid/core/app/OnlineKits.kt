package org.hydrogenoid.core.app

import org.hydrogenoid.core.format.Json
import org.hydrogenoid.core.xml.XmlParser

/** Kit publié sur hydrogen-music.org (index des « Sound Libraries » d'Hydrogen). */
data class OnlineKit(
    val name: String,
    val url: String,
    /** Empreinte SHA-256 du fichier (hexadécimal), vide si l'index n'en donne pas. */
    val sha256: String = "",
    val author: String = "",
    val description: String = "",
    val license: String = "",
    /** Taille du fichier en octets, 0 si inconnue. */
    val sizeBytes: Long = 0,
    /** Nom du dossier du kit une fois installé (Hydrogen 1.2+). */
    val folderName: String = "",
    val instruments: Int = 0,
    val samples: Int = 0,
)

data class OnlineKitIndex(
    val kits: List<OnlineKit>,
    /** Adresse d'où vient la liste. */
    val source: String,
    /** Date de mise à jour de la liste (horloge murale, ms), 0 si inconnue. */
    val fetchedAtMs: Long = 0,
    /** Liste lue dans le cache local (pas de réseau). */
    val fromCache: Boolean = false,
)

/**
 * Lecture des deux formats publiés par le site d'Hydrogen :
 * - `feeds/index.json` (Hydrogen 2.0) : nom, adresse, empreinte, taille, licence… ;
 * - `feeds/drumkit_list.php` (Hydrogen 0.9 à 1.2) : XML, sans empreinte ni taille.
 */
object OnlineKitIndexParser {
    fun parse(text: String): List<OnlineKit> {
        val trimmed = text.trimStart('\uFEFF', ' ', '\n', '\r', '\t')
        return if (trimmed.startsWith("<")) parseXmlFeed(trimmed) else parseJson(trimmed)
    }

    fun parseJson(text: String): List<OnlineKit> {
        val root = Json.parse(text) as? Map<*, *> ?: throw IllegalArgumentException("Index JSON inattendu")
        val list = root["drumkits"] as? List<*> ?: return emptyList()
        return list.mapNotNull { item ->
            val m = item as? Map<*, *> ?: return@mapNotNull null
            fun str(key: String) = (m[key] as? String)?.trim().orEmpty()
            fun num(key: String) = (m[key] as? Double)?.toLong() ?: 0L
            val name = str("name")
            val url = str("url")
            if (name.isEmpty() || !isHttpUrl(url)) return@mapNotNull null
            OnlineKit(
                name = name, url = url, sha256 = str("hash").lowercase().takeIf { isSha256(it) }.orEmpty(),
                author = cleanText(str("author")), description = cleanText(str("description")),
                license = cleanText(str("license")), sizeBytes = num("size"), folderName = str("folderName"),
                instruments = num("instruments").toInt(), samples = num("samples").toInt(),
            )
        }.sortedBy { it.name.lowercase() }
    }

    fun parseXmlFeed(text: String): List<OnlineKit> {
        val root = XmlParser.parse(text)
        return root.childrenNamed("drumkit").mapNotNull { e ->
            val name = e.string("name").trim()
            val url = e.string("url").trim()
            if (name.isEmpty() || !isHttpUrl(url)) return@mapNotNull null
            OnlineKit(
                name = name, url = url, author = cleanText(e.string("author")),
                description = cleanText(e.string("info")), license = cleanText(e.string("license")),
            )
        }.sortedBy { it.name.lowercase() }
    }

    private fun isHttpUrl(url: String) = url.startsWith("http://") || url.startsWith("https://")

    private fun isSha256(s: String) = s.length == 64 && s.all { it in '0'..'9' || it in 'a'..'f' }

    /**
     * UTF-8 relu comme du Latin-1 dans l'index (« MaurÃ­cio » pour « Maurício ») :
     * réparé quand la relecture donne un UTF-8 valide.
     */
    fun fixMojibake(s: String): String {
        if (s.none { it == 'Ã' || it == 'Â' } || s.any { it.code > 0xFF }) return s
        val bytes = ByteArray(s.length) { s[it].code.toByte() }
        return runCatching { bytes.decodeToString(throwOnInvalidSequence = true) }.getOrDefault(s)
    }

    /** Les descriptions de kits sont parfois du texte riche de Qt (HTML) : on n'en garde que le texte. */
    fun cleanText(raw: String): String {
        val s = fixMojibake(raw)
        if (!s.contains('<')) return s.trim()
        return s.replace(Regex("(?s)<style.*?</style>"), "")
            .replace(Regex("(?s)<head>.*?</head>"), "")
            .replace(Regex("<br\\s*/?>|</p>"), "\n")
            .replace(Regex("<[^>]+>"), "")
            .replace("&quot;", "\"").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&nbsp;", " ")
            .lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("p, li") }
            .joinToString("\n")
    }
}

/** Accès réseau aux kits en ligne (implémenté sur la JVM : Android et PC). */
interface OnlineKitService {
    /** Télécharge la liste à jour (et la met en cache). Bloquant : hors du fil de l'interface. */
    fun fetchIndex(): OnlineKitIndex
    /** Dernière liste téléchargée, ou null. */
    fun cachedIndex(): OnlineKitIndex?
    /**
     * Télécharge l'archive du kit dans un fichier temporaire, vérifie sa taille
     * et son empreinte SHA-256, et renvoie le fichier prêt à installer.
     * [progress] reçoit (octets reçus, total ou 0). Bloquant.
     */
    fun download(kit: OnlineKit, progress: (Long, Long) -> Unit): ImportSource
    /** Interrompt le téléchargement en cours (il lève alors une exception). */
    fun cancel()
    /** Supprime les fichiers temporaires laissés par [download]. */
    fun cleanup(source: ImportSource)
}

// ---------------------------------------------------------------- Patterns et chansons en ligne

/** Comparaison de noms de kits : casse et ponctuation ignorées, anciens noms reconnus. */
object KitNames {
    /** « GMkit » est l'ancien nom de GMRockKit (mêmes instruments, même numérotation). */
    private val ALIASES = mapOf("gmkit" to "gmrockkit")

    fun normalize(name: String): String =
        name.lowercase().filter { it.isLetterOrDigit() }.let { ALIASES[it] ?: it }

    fun same(a: String, b: String): Boolean = a.isNotBlank() && b.isNotBlank() && normalize(a) == normalize(b)
}

enum class OnlineItemKind { PATTERN, SONG }

/** Pattern ou chanson partagé par les utilisateurs d'Hydrogen (dépôt « Song-and-pattern-repository »). */
data class OnlineLibraryItem(
    val kind: OnlineItemKind,
    val name: String,
    val url: String,
    /** Empreinte SHA-256 du fichier (hexadécimal), vide si l'index n'en donne pas. */
    val sha256: String = "",
    val sizeBytes: Long = 0,
    val author: String = "",
    val description: String = "",
    val license: String = "",
    /** Dossier du dépôt : kit prévu (patterns) ou collection (chansons). */
    val folder: String = "",
    /** Patterns : nombre de notes ; chansons : nombre de patterns. */
    val count: Int = 0,
) {
    /** Nom du fichier, tiré de l'adresse. */
    val fileName: String
        get() = OnlineLibraryParser.decodePath(url.substringBefore('?').substringAfterLast('/'))
}

data class OnlineLibrary(
    val patterns: List<OnlineLibraryItem>,
    val songs: List<OnlineLibraryItem>,
    /** Adresse d'où vient la liste. */
    val source: String,
    /** Date de mise à jour de la liste (horloge murale, ms), 0 si inconnue. */
    val fetchedAtMs: Long = 0,
    /** Liste lue dans le cache local (pas de réseau). */
    val fromCache: Boolean = false,
)

/** Lecture de l'index JSON du dépôt de patterns et de chansons d'Hydrogen (Hydrogen 2.0). */
object OnlineLibraryParser {
    /** Renvoie (patterns, chansons), triés par dossier puis par nom. */
    fun parse(text: String): Pair<List<OnlineLibraryItem>, List<OnlineLibraryItem>> {
        val root = Json.parse(text.trimStart('\uFEFF', ' ', '\n', '\r', '\t')) as? Map<*, *>
            ?: throw IllegalArgumentException("Index JSON inattendu")
        fun items(key: String, kind: OnlineItemKind, countKey: String) =
            (root[key] as? List<*>).orEmpty().mapNotNull { entry ->
                val m = entry as? Map<*, *> ?: return@mapNotNull null
                fun str(k: String) = (m[k] as? String)?.trim().orEmpty()
                fun num(k: String) = (m[k] as? Double)?.toLong() ?: 0L
                val url = str("url")
                val name = str("name").ifEmpty { decodePath(url.substringAfterLast('/')).substringBeforeLast('.') }
                if (name.isEmpty() || !(url.startsWith("https://") || url.startsWith("http://"))) return@mapNotNull null
                val segments = url.substringBefore('?').split('/')
                OnlineLibraryItem(
                    kind = kind, name = OnlineKitIndexParser.fixMojibake(name), url = url,
                    sha256 = str("hash").lowercase().takeIf { h -> h.length == 64 && h.all { it in '0'..'9' || it in 'a'..'f' } }.orEmpty(),
                    sizeBytes = num("size"),
                    author = OnlineKitIndexParser.cleanText(str("author")),
                    description = OnlineKitIndexParser.cleanText(str("description")).takeUnless { it == "..." }.orEmpty(),
                    license = OnlineKitIndexParser.cleanText(str("license")),
                    folder = segments.getOrNull(segments.size - 2)?.let { decodePath(it).replace('_', ' ') }
                        ?.takeUnless { it.equals("unknown", ignoreCase = true) }.orEmpty(),
                    count = num(countKey).toInt(),
                )
            }.sortedWith(compareBy({ it.folder.lowercase() }, { it.name.lowercase() }))
        return items("patterns", OnlineItemKind.PATTERN, "notes") to items("songs", OnlineItemKind.SONG, "patterns")
    }

    /** « 5-4%20meter.h2pattern » → « 5-4 meter.h2pattern » (UTF-8). */
    fun decodePath(s: String): String {
        if ('%' !in s) return s
        val out = ArrayList<Byte>(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '%' && i + 2 < s.length) {
                val v = s.substring(i + 1, i + 3).toIntOrNull(16)
                if (v != null) {
                    out += v.toByte()
                    i += 3
                    continue
                }
            }
            c.toString().encodeToByteArray().forEach { out += it }
            i++
        }
        return out.toByteArray().decodeToString()
    }
}

/** Accès réseau aux patterns et chansons en ligne (implémenté sur la JVM : Android et PC). */
interface OnlineLibraryService {
    /** Télécharge la liste à jour (et la met en cache). Bloquant : hors du fil de l'interface. */
    fun fetchLibrary(): OnlineLibrary
    /** Dernière liste téléchargée, ou null. */
    fun cachedLibrary(): OnlineLibrary?
    /** Télécharge un pattern ou une chanson (petit fichier) ; taille et empreinte vérifiées. Bloquant. */
    fun downloadItem(item: OnlineLibraryItem): ByteArray
}
