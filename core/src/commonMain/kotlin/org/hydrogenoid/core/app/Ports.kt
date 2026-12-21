package org.hydrogenoid.core.app

import org.hydrogenoid.core.model.Drumkit
import org.hydrogenoid.core.model.Instrument
import org.hydrogenoid.core.model.Layer

/** Fichier ou dossier choisi par l'utilisateur (sélecteur Android ou PC). */
interface ImportSource {
    val displayName: String
    /** Contenu complet (chansons, MIDI, patterns : fichiers de taille modeste). */
    fun readBytes(): ByteArray
}

/** Kit installé ou disponible en lecture seule (ex. kits d'Hydrogen sur le PC). */
data class KitInfo(
    val name: String,
    val author: String,
    val license: String,
    val info: String,
    val directory: String,
    val instrumentCount: Int,
    val readOnly: Boolean,
    /** Kit fourni avec l'application. */
    val bundled: Boolean = false,
)

interface KitRepository {
    fun list(): List<KitInfo>
    fun load(directory: String): Drumkit
    fun findByName(name: String): KitInfo?
    /** Installe une archive (.h2drumkit, .zip, .tar) ou un dossier ; retourne le kit installé. */
    fun install(source: ImportSource): KitInfo
    fun delete(kit: KitInfo): Boolean
    /** Écrit le kit au format .h2drumkit (tar.gz d'Hydrogen) dans [destinationPath]. */
    fun exportH2Drumkit(kit: KitInfo, destinationPath: String)
    /** Chemin absolu de l'échantillon d'une couche, ou null s'il est introuvable. */
    fun resolveSample(instrument: Instrument, layer: Layer, songPath: String?): String?
}

/** Accès aux fichiers de l'application (chemins absolus, séparateur « / »). */
interface Storage {
    val songsDir: String
    val exportsDir: String
    val tempDir: String
    fun readText(path: String): String
    fun writeText(path: String, text: String)
    fun readBytes(path: String): ByteArray
    fun writeBytes(path: String, bytes: ByteArray)
    fun exists(path: String): Boolean
    fun delete(path: String): Boolean
    fun mkdirs(path: String)
    fun list(dir: String, extensions: Set<String>): List<String>
    fun join(dir: String, name: String): String
    fun fileName(path: String): String
    fun loadSettings(): Map<String, String>
    fun saveSettings(values: Map<String, String>)
}

enum class DocumentKind(val extension: String, val mime: String, val label: String) {
    SONG("h2song", "application/octet-stream", "Chanson Hydrogen"),
    PATTERN("h2pattern", "application/octet-stream", "Pattern Hydrogen"),
    MIDI("mid", "audio/midi", "Fichier MIDI"),
    KIT("h2drumkit", "application/octet-stream", "Kit Hydrogen"),
    WAV("wav", "audio/wav", "Audio WAV"),
    LOG("txt", "text/plain", "Journal (texte)"),
}

data class MidiDeviceInfo(
    val id: String,
    val name: String,
    val manufacturer: String = "",
    /** Détails pour le journal (type USB/Bluetooth/virtuel, identifiants USB…). */
    val details: String = "",
    /** Port logiciel (autre appli, « Midi Through »…) plutôt qu'un appareil branché. */
    val virtual: Boolean = false,
) {
    /** Port virtuel : jamais connecté automatiquement. */
    val isVirtual: Boolean
        get() = virtual || listOf("through", "virtual", "virtuel").any { name.contains(it, ignoreCase = true) }
}

/**
 * Services propres à la plate-forme, fournis par l'application Android ou PC.
 * Les rappels sont exécutés sur le fil de l'interface.
 */
interface PlatformServices {
    /** « Android », « Linux », « Windows »… */
    val platformName: String
    val isMobile: Boolean

    /** Demande un fichier à ouvrir (null si annulé). */
    fun openDocument(kind: DocumentKind, onResult: (ImportSource?) -> Unit)
    /** Demande un dossier de kit à importer (null si annulé ou non pris en charge). */
    fun openKitFolder(onResult: (ImportSource?) -> Unit)

    /**
     * Enregistre un document : [produce] écrit le contenu dans le fichier local
     * fourni ; la plate-forme le place ensuite à l'endroit choisi par l'utilisateur.
     * [onDone] reçoit l'emplacement final lisible (null si annulé ou en échec).
     */
    fun saveDocument(kind: DocumentKind, suggestedName: String, produce: suspend (localPath: String) -> Boolean, onDone: (String?) -> Unit)

    /** Liste des entrées MIDI disponibles (pads DR-101 en USB, etc.). */
    fun midiInputs(): List<MidiDeviceInfo>
    /** Ouvre une entrée MIDI ; les messages sont transmis à [onMessage] (status, d1, d2, horodatage ns). */
    fun openMidiInput(id: String, onMessage: (Int, Int, Int, Long) -> Unit): Boolean
    fun closeMidiInputs()

    /**
     * Signale l'arrivée ou le départ d'une entrée MIDI (DR-101 branchée ou
     * débranchée) ; [onChange] est appelé sur le fil de l'interface.
     */
    fun watchMidiDevices(onChange: () -> Unit) {}

    /** Garde l'écran allumé pendant la lecture (Android). */
    fun keepScreenOn(on: Boolean) {}

    /** Début / fin de lecture (Android : service de premier plan pour jouer écran éteint). */
    fun playbackChanged(playing: Boolean) {}
}
