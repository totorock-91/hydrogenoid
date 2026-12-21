package org.hydrogenoid.core.app

/**
 * Noms de fichier et de dossier tirés de données extérieures (nom d'un kit dans son
 * drumkit.xml, nom d'une chanson ou d'un pattern) : jamais de séparateur, jamais « . » ni
 * « .. » (qui désigneraient le dossier lui-même ou son parent), pas de fichier caché, pas de
 * nom réservé de Windows, longueur bornée.
 */
object SafeNames {
    private val FORBIDDEN = Regex("[\\\\/:*?\"<>|\\u0000-\\u001F]")
    private val WINDOWS_RESERVED = Regex("^(CON|PRN|AUX|NUL|COM[0-9]|LPT[0-9])(\\..*)?$", RegexOption.IGNORE_CASE)
    private const val MAX_LENGTH = 120

    fun fileName(name: String, fallback: String): String {
        var s = name.trim().replace(FORBIDDEN, "_").trimStart('.', ' ').trimEnd('.', ' ')
        if (s.length > MAX_LENGTH) s = s.take(MAX_LENGTH).trimEnd('.', ' ')
        if (s.isEmpty()) return fallback
        if (WINDOWS_RESERVED.matches(s)) s = "_$s"
        return s
    }
}
