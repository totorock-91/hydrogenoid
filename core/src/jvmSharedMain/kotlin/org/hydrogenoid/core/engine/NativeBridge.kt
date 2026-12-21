package org.hydrogenoid.core.engine

/**
 * Fonctions natives du moteur (engine/src/jni_bridge.cpp). Les tableaux
 * d'arguments suivent la disposition documentée dans jni_bridge.cpp.
 * La bibliothèque « h2engine » doit être chargée avant le premier appel
 * (voir [NativeLibrary]).
 */
object NativeBridge {
    @JvmStatic external fun nVersion(): Int
    @JvmStatic external fun nCreate(sampleRate: Int, bufferFrames: Int): Long
    @JvmStatic external fun nDestroy(handle: Long)
    @JvmStatic external fun nStartAudio(handle: Long): Boolean
    @JvmStatic external fun nStopAudio(handle: Long)
    @JvmStatic external fun nAudioDescription(handle: Long): String
    @JvmStatic external fun nSampleRate(handle: Long): Int
    @JvmStatic external fun nCpuLoad(handle: Long): Float
    @JvmStatic external fun nCollect(handle: Long)

    @JvmStatic external fun nKitBegin(handle: Long): Long
    @JvmStatic external fun nKitAddInstrument(builder: Long, id: Int, name: String, ints: IntArray, floats: FloatArray): Int
    @JvmStatic external fun nKitAddLayer(
        builder: Long, instrument: Int, component: Int, componentGain: Float,
        minVelocity: Float, maxVelocity: Float, gain: Float, pitch: Float, path: String,
    ): Int
    /** Éditeur d'échantillons d'Hydrogen pour la dernière couche ajoutée : [mode, début, boucle, fin, nombre], enveloppes (position, valeur). */
    @JvmStatic external fun nKitLayerEdits(builder: Long, instrument: Int, component: Int, loops: IntArray, volume: IntArray, pan: IntArray)
    /** Forme d'onde (mono) d'un fichier, après les réglages s'ils sont donnés : [trames, fréquence, min, max, …]. */
    @JvmStatic external fun nSampleOverview(path: String, buckets: Int, loops: IntArray, volume: IntArray, pan: IntArray): FloatArray?
    @JvmStatic external fun nKitCommit(handle: Long, builder: Long)
    @JvmStatic external fun nKitDiscard(builder: Long)

    @JvmStatic external fun nSongBegin(): Long
    @JvmStatic external fun nSongSetGlobals(
        builder: Long, bpm: Float, swing: Float, humanizeTime: Float, humanizeVelocity: Float, timeline: Boolean,
    )
    @JvmStatic external fun nSongAddPattern(
        builder: Long, length: Int, denominator: Int, positions: IntArray, instruments: IntArray,
        velocities: FloatArray, pans: FloatArray, leadLags: FloatArray, pitches: FloatArray,
        probabilities: FloatArray, lengths: IntArray, noteOffs: BooleanArray,
    ): Int
    /** Automation de vélocité du mode chanson : x = colonne + position dans la colonne, y = facteur. */
    @JvmStatic external fun nSongSetVelocityAutomation(builder: Long, xs: FloatArray, ys: FloatArray)
    @JvmStatic external fun nSongAddColumn(builder: Long, patterns: IntArray, bpm: Float)
    @JvmStatic external fun nSongCommit(handle: Long, builder: Long)
    @JvmStatic external fun nSongDiscard(builder: Long)

    @JvmStatic external fun nPlay(handle: Long, countInBars: Int)
    @JvmStatic external fun nStop(handle: Long, rewind: Boolean)
    @JvmStatic external fun nLocate(handle: Long, tick: Long)
    @JvmStatic external fun nSetMode(handle: Long, mode: Int)
    @JvmStatic external fun nSetBpm(handle: Long, bpm: Float)
    @JvmStatic external fun nSetLoop(handle: Long, loop: Boolean)
    @JvmStatic external fun nSetPatternSelection(handle: Long, patterns: IntArray, immediate: Boolean)
    @JvmStatic external fun nSetMetronome(handle: Long, enabled: Boolean, volume: Float)
    @JvmStatic external fun nSetGroove(handle: Long, swing: Float, humanizeTime: Float, humanizeVelocity: Float)
    @JvmStatic external fun nTransport(handle: Long, out: DoubleArray)

    @JvmStatic external fun nSetMix(handle: Long, instrument: Int, volume: Float, pan: Float, muted: Boolean, soloed: Boolean)
    @JvmStatic external fun nSetCompressor(handle: Long, instrument: Int, enabled: Boolean, values: FloatArray)
    @JvmStatic external fun nSetReverb(handle: Long, instrument: Int, enabled: Boolean, values: FloatArray)
    @JvmStatic external fun nSetInstrumentParams(handle: Long, instrument: Int, ints: IntArray, floats: FloatArray)
    @JvmStatic external fun nSetMaster(handle: Long, volume: Float, limiter: Boolean)
    @JvmStatic external fun nMeters(handle: Long, out: FloatArray, maxInstruments: Int): Int

    @JvmStatic external fun nTrigger(handle: Long, instrument: Int, velocity: Float)
    @JvmStatic external fun nMidi(handle: Long, status: Int, data1: Int, data2: Int, timestampNs: Long)
    @JvmStatic external fun nSetMidiConfig(handle: Long, channel: Int, clockSync: Boolean, transportFollow: Boolean, offsetMs: Float)

    @JvmStatic external fun nRender(
        handle: Long, path: String, sampleRate: Int, bitDepth: Int, mode: Int, loops: Int,
        tailSeconds: Float, includeMetronome: Boolean, stemsDir: String,
    ): Int
    @JvmStatic external fun nRenderProgress(handle: Long): Float
    @JvmStatic external fun nCancelRender(handle: Long)

    /** Interpolation des notes transposées ou rééchantillonnées : 0 linéaire … 4 Hermite (Hydrogen). */
    @JvmStatic external fun nSetInterpolation(handle: Long, mode: Int)

    /** [out] : fréquence, rafale, tampon, capacité (trames), latence estimée (ms). */
    @JvmStatic external fun nAudioInfo(handle: Long, out: DoubleArray)
    @JvmStatic external fun nSetBufferFrames(handle: Long, frames: Int): Boolean
    @JvmStatic external fun nOutputDevices(handle: Long): Array<String>
    @JvmStatic external fun nSetOutputDevice(handle: Long, name: String): Boolean

    /** [out] : voix volées, commandes perdues, MIDI perdus, notes perdues, xruns, crête CPU ‰, tampon, journal perdu. */
    @JvmStatic external fun nStats(handle: Long, out: LongArray)
    /** Prochain message du moteur « niveau\tétiquette\ttexte », ou null. */
    @JvmStatic external fun nPollLog(): String?
}

/** Chargement de la bibliothèque native, différent sur Android et sur PC. */
object NativeLibrary {
    @Volatile private var loaded = false

    /** [loader] charge « h2engine » (System.loadLibrary sur Android, chemin explicite sur PC). */
    @Synchronized
    fun ensureLoaded(loader: () -> Unit) {
        if (loaded) return
        loader()
        loaded = true
    }

    val isLoaded: Boolean get() = loaded
}
