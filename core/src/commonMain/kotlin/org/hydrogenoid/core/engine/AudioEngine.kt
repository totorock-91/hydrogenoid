package org.hydrogenoid.core.engine

import org.hydrogenoid.core.model.CompressorSettings
import org.hydrogenoid.core.model.Instrument
import org.hydrogenoid.core.model.PlaybackMode
import org.hydrogenoid.core.model.ReverbSettings
import org.hydrogenoid.core.model.Song

data class TransportState(
    val playing: Boolean = false,
    val mode: PlaybackMode = PlaybackMode.PATTERN,
    val tick: Double = 0.0,
    /** Mode chanson : colonne en cours (-1 si aucune). */
    val column: Int = -1,
    /** Position dans la colonne (mode chanson) ou dans le cycle de patterns (mode pattern). */
    val tickInColumn: Double = 0.0,
    val bpm: Float = 120f,
    val cycleLength: Int = 192,
    /** Le tempo suit une horloge MIDI externe. */
    val clockLocked: Boolean = false,
    /** Temps restants du décompte avant le départ (0 : pas de décompte en cours). */
    val countInBeats: Int = 0,
)

/** Niveaux crête par instrument (gauche, droite) et réduction de gain du compresseur. */
class MeterFrame(val peaksL: FloatArray, val peaksR: FloatArray, val gainReductionDb: FloatArray, val masterL: Float, val masterR: Float)

data class LoadReport(val missingSamples: List<String>, val loadedLayers: Int)

enum class ExportFormat(val bits: Int) { PCM16(16), PCM24(24), FLOAT32(32) }

/**
 * Interpolation des notes transposées ou rééchantillonnées (échantillons à 44,1 kHz joués à
 * 48 kHz…) : les cinq méthodes d'Hydrogen, dans le même ordre ; linéaire par défaut, comme Hydrogen.
 */
enum class Interpolation(val label: String) {
    LINEAR("Linéaire (comme Hydrogen)"),
    COSINE("Cosinus"),
    THIRD("Cubique « third »"),
    CUBIC("Cubique"),
    HERMITE("Hermite (plus fidèle aux aigus)"),
}

/** Forme d'onde d'un échantillon pour l'éditeur : pour chaque colonne, minimum et maximum (mono). */
class SampleOverview(val frames: Int, val sampleRate: Int, val min: FloatArray, val max: FloatArray) {
    val seconds: Float get() = if (sampleRate > 0) frames.toFloat() / sampleRate else 0f
}

/** État de la sortie audio : taille des tampons et latence estimée. */
data class AudioInfo(
    val sampleRate: Int,
    /** Android : rafale matérielle ; PC : période. */
    val framesPerBurst: Int,
    val bufferFrames: Int,
    val capacityFrames: Int,
    /** Latence de sortie estimée en millisecondes, -1 si inconnue. */
    val latencyMs: Double,
)

/** Message du moteur natif pour le journal de session. */
data class EngineLogLine(val level: Int, val tag: String, val message: String)

/** Compteurs du moteur (totaux depuis sa création ; crête CPU depuis la lecture précédente). */
data class EngineStats(
    val voicesStolen: Long = 0,
    val commandsDropped: Long = 0,
    val midiDropped: Long = 0,
    val notesDropped: Long = 0,
    /** Décrochages de la sortie audio (xruns), -1 si inconnu. */
    val xruns: Long = -1,
    val peakCpuLoad: Float = 0f,
    val bufferFrames: Int = 0,
    val logDropped: Long = 0,
)

data class RenderRequest(
    val path: String,
    val sampleRate: Int = 44100,
    val format: ExportFormat = ExportFormat.PCM16,
    val mode: PlaybackMode = PlaybackMode.SONG,
    /** Mode chanson : nombre de répétitions ; mode pattern : nombre de boucles. */
    val loops: Int = 1,
    /** Durée max rendue après la fin (relâchements, réverbs) ; 0 = coupe pile à la fin. */
    val tailSeconds: Float = 3f,
    val includeMetronome: Boolean = false,
    /** Si non vide, écrit aussi une piste stéréo par instrument dans ce dossier. */
    val stemsDirectory: String = "",
)

data class MidiSettings(
    /** -1 = tous les canaux (omni), sinon 0..15. */
    val channel: Int = -1,
    val clockSync: Boolean = false,
    val transportFollow: Boolean = false,
    val syncOffsetMs: Float = 0f,
)

/**
 * Moteur audio vu par l'application (implémenté par le moteur natif sur Android
 * et sur PC, ou par un moteur factice pour les tests).
 */
interface AudioEngine {
    val sampleRate: Int
    val isRunning: Boolean
    fun start(): Boolean
    fun stop()
    fun release()
    fun description(): String
    fun cpuLoad(): Float

    /** Charge les instruments de la chanson (échantillons résolus par [resolve]). */
    fun loadInstruments(instruments: List<Instrument>, resolve: (Instrument, Int, Int) -> String?): LoadReport
    /** Charge les patterns, la séquence et le tempo de la chanson. */
    fun loadSong(song: Song)

    /** [countInBars] > 0 : autant de mesures de clics avant le départ, calé à l'échantillon près. */
    fun play(countInBars: Int = 0)
    fun stopTransport(rewind: Boolean)
    fun locate(tick: Long)
    fun setMode(mode: PlaybackMode)
    fun setBpm(bpm: Float)
    fun setLoop(loop: Boolean)
    fun setPatternSelection(patterns: List<Int>, immediate: Boolean)
    fun setMetronome(enabled: Boolean, volume: Float)
    fun setGroove(swing: Float, humanizeTime: Float, humanizeVelocity: Float)
    fun transport(): TransportState

    fun setMix(index: Int, volume: Float, pan: Float, muted: Boolean, soloed: Boolean)
    fun setCompressor(index: Int, settings: CompressorSettings)
    fun setReverb(index: Int, settings: ReverbSettings)
    fun setInstrumentParams(index: Int, instrument: Instrument)
    fun setMaster(volume: Float, limiter: Boolean)
    fun meters(count: Int): MeterFrame

    fun trigger(index: Int, velocity: Float)
    fun midiMessage(status: Int, data1: Int, data2: Int, timestampNs: Long)
    fun setMidiSettings(settings: MidiSettings)

    /** Bloquant : à appeler hors du fil de l'interface. 0 = succès. */
    fun render(request: RenderRequest): Int
    fun renderProgress(): Float
    fun cancelRender()

    /** Messages du moteur en attente (journal de session). */
    fun pollLogs(): List<EngineLogLine> = emptyList()
    fun stats(): EngineStats? = null

    /** Sortie audio : tampons et latence (null si pas de sortie ouverte). */
    fun audioInfo(): AudioInfo? = null
    /** Interpolation des notes transposées ou rééchantillonnées. */
    fun setInterpolation(mode: Interpolation) {}
    /** Forme d'onde d'un fichier (après [edit] s'il est donné), ou null. Bloquant : hors du fil de l'interface. */
    fun sampleOverview(path: String, buckets: Int, edit: org.hydrogenoid.core.model.SampleEdit?): SampleOverview? = null
    /** Tampon de sortie en trames, 0 = automatique. */
    fun setBufferFrames(frames: Int): Boolean = false
    /** PC : périphériques de sortie disponibles, et celui à utiliser ("" = celui du système). */
    fun outputDevices(): List<String> = emptyList()
    fun setOutputDevice(name: String): Boolean = false
}
