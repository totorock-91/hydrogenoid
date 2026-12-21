package org.hydrogenoid.core.engine

import org.hydrogenoid.core.log.Log
import org.hydrogenoid.core.model.CompressorSettings
import org.hydrogenoid.core.model.Instrument
import org.hydrogenoid.core.model.MAX_INSTRUMENTS
import org.hydrogenoid.core.model.PlaybackMode
import org.hydrogenoid.core.model.ReverbSettings
import org.hydrogenoid.core.model.Song

/**
 * Moteur natif (C++) partagé par Android (Oboe) et le PC (miniaudio).
 * La bibliothèque doit avoir été chargée via [NativeLibrary].
 */
class NativeAudioEngine(requestedSampleRate: Int, bufferFrames: Int = 0) : AudioEngine {

    private var handle: Long = NativeBridge.nCreate(requestedSampleRate, bufferFrames)
    private val transportBuffer = DoubleArray(9)
    private var running = false

    override val sampleRate: Int = NativeBridge.nSampleRate(handle)
    override val isRunning: Boolean get() = running

    override fun start(): Boolean {
        running = NativeBridge.nStartAudio(handle)
        return running
    }

    override fun stop() {
        NativeBridge.nStopAudio(handle)
        running = false
    }

    override fun release() {
        if (handle != 0L) {
            NativeBridge.nDestroy(handle)
            handle = 0L
            running = false
        }
    }

    override fun description(): String = NativeBridge.nAudioDescription(handle)

    override fun cpuLoad(): Float = NativeBridge.nCpuLoad(handle)

    override fun loadInstruments(instruments: List<Instrument>, resolve: (Instrument, Int, Int) -> String?): LoadReport {
        val builder = NativeBridge.nKitBegin(handle)
        val missing = mutableListOf<String>()
        var loaded = 0
        try {
            for ((index, inst) in instruments.take(MAX_INSTRUMENTS).withIndex()) {
                val c = inst.compressor
                val r = inst.reverb
                val ints = intArrayOf(
                    if (inst.isMuted) 1 else 0, if (inst.isSoloed) 1 else 0,
                    if (c.enabled) 1 else 0, if (r.enabled) 1 else 0,
                ) + paramInts(inst)
                val floats = floatArrayOf(inst.volume, inst.pan) + paramFloats(inst) + compressorValues(c) + reverbValues(r)
                val engineIndex = NativeBridge.nKitAddInstrument(builder, inst.id, inst.name, ints, floats)
                if (engineIndex != index) break
                for ((ci, component) in inst.components.withIndex()) {
                    for ((li, layer) in component.layers.withIndex()) {
                        val path = resolve(inst, ci, li)
                        if (path == null) {
                            missing += "${inst.name} : ${layer.filename}"
                            continue
                        }
                        val rc = NativeBridge.nKitAddLayer(
                            builder, index, ci, component.gain, layer.minVelocity, layer.maxVelocity,
                            layer.gain, layer.pitch, path,
                        )
                        if (rc == 0) loaded++ else missing += "${inst.name} : ${layer.filename}"
                        // Réglages de l'éditeur d'échantillons d'Hydrogen (chansons), appliqués au chargement.
                        val edit = layer.sampleEdit
                        if (rc == 0 && edit != null && edit.isModified) {
                            val mode = when (edit.mode) { "reverse" -> 1; "pingpong" -> 2; else -> 0 }
                            NativeBridge.nKitLayerEdits(
                                builder, index, ci,
                                intArrayOf(mode, edit.startFrame, edit.loopFrame, edit.endFrame, edit.loops),
                                edit.volumeEnvelope.flatMap { listOf(it.first, it.second) }.toIntArray(),
                                edit.panEnvelope.flatMap { listOf(it.first, it.second) }.toIntArray(),
                            )
                            if (edit.useRubber != 0) {
                                Log.w("kit", "« ${inst.name} » : étirement Rubber Band d'Hydrogen non pris en charge (échantillon joué sans)")
                            }
                        }
                    }
                }
            }
            NativeBridge.nKitCommit(handle, builder)
        } catch (t: Throwable) {
            NativeBridge.nKitDiscard(builder)
            throw t
        }
        return LoadReport(missing, loaded)
    }

    override fun loadSong(song: Song) {
        val builder = NativeBridge.nSongBegin()
        NativeBridge.nSongSetGlobals(
            builder, song.bpm, song.swingFactor, song.humanizeTime, song.humanizeVelocity, song.isTimelineActivated,
        )
        if (song.velocityAutomation.isNotEmpty()) {
            val points = song.velocityAutomation
            NativeBridge.nSongSetVelocityAutomation(
                builder, FloatArray(points.size) { points[it].first }, FloatArray(points.size) { points[it].second },
            )
        }
        val idToIndex = HashMap<Int, Int>()
        song.instruments.forEachIndexed { i, inst -> if (!idToIndex.containsKey(inst.id)) idToIndex[inst.id] = i }
        for (p in song.patterns) {
            val notes = p.notes.filter { idToIndex.containsKey(it.instrumentId) && it.position in 0 until p.length }
            val n = notes.size
            NativeBridge.nSongAddPattern(
                builder, p.length, p.denominator,
                IntArray(n) { notes[it].position },
                IntArray(n) { idToIndex.getValue(notes[it].instrumentId) },
                FloatArray(n) { notes[it].velocity },
                FloatArray(n) { notes[it].pan },
                FloatArray(n) { notes[it].leadLag },
                FloatArray(n) { notes[it].totalPitch },
                FloatArray(n) { notes[it].probability },
                IntArray(n) { notes[it].length },
                BooleanArray(n) { notes[it].noteOff },
            )
        }
        val nameToIndex = song.patterns.withIndex().associate { it.value.name to it.index }
        for ((column, patterns) in song.sequence.withIndex()) {
            // Patterns virtuels d'Hydrogen : un pattern peut en déclencher d'autres.
            val expanded = LinkedHashSet<Int>()
            fun add(index: Int, depth: Int) {
                if (depth > 8 || !expanded.add(index)) return
                val name = song.patterns.getOrNull(index)?.name ?: return
                song.virtualPatterns[name]?.forEach { v -> nameToIndex[v]?.let { add(it, depth + 1) } }
            }
            patterns.forEach { add(it, 0) }
            val marker = if (song.isTimelineActivated) song.tempoMarkers.lastOrNull { it.column == column }?.bpm ?: 0f else 0f
            NativeBridge.nSongAddColumn(builder, expanded.toIntArray(), marker)
        }
        NativeBridge.nSongCommit(handle, builder)
    }

    override fun play(countInBars: Int) = NativeBridge.nPlay(handle, countInBars)
    override fun stopTransport(rewind: Boolean) = NativeBridge.nStop(handle, rewind)
    override fun locate(tick: Long) = NativeBridge.nLocate(handle, tick)
    override fun setMode(mode: PlaybackMode) = NativeBridge.nSetMode(handle, if (mode == PlaybackMode.SONG) 1 else 0)
    override fun setBpm(bpm: Float) = NativeBridge.nSetBpm(handle, bpm)
    override fun setLoop(loop: Boolean) = NativeBridge.nSetLoop(handle, loop)
    override fun setPatternSelection(patterns: List<Int>, immediate: Boolean) =
        NativeBridge.nSetPatternSelection(handle, patterns.toIntArray(), immediate)
    override fun setMetronome(enabled: Boolean, volume: Float) = NativeBridge.nSetMetronome(handle, enabled, volume)
    override fun setGroove(swing: Float, humanizeTime: Float, humanizeVelocity: Float) =
        NativeBridge.nSetGroove(handle, swing, humanizeTime, humanizeVelocity)

    override fun transport(): TransportState {
        NativeBridge.nTransport(handle, transportBuffer)
        val b = transportBuffer
        return TransportState(
            playing = b[0] != 0.0,
            mode = if (b[1].toInt() == 1) PlaybackMode.SONG else PlaybackMode.PATTERN,
            tick = b[2],
            column = b[3].toInt(),
            tickInColumn = b[4],
            bpm = b[5].toFloat(),
            cycleLength = b[6].toInt(),
            clockLocked = b[7] != 0.0,
            countInBeats = b[8].toInt(),
        )
    }

    override fun setMix(index: Int, volume: Float, pan: Float, muted: Boolean, soloed: Boolean) =
        NativeBridge.nSetMix(handle, index, volume, pan, muted, soloed)

    override fun setCompressor(index: Int, settings: CompressorSettings) =
        NativeBridge.nSetCompressor(handle, index, settings.enabled, compressorValues(settings))

    override fun setReverb(index: Int, settings: ReverbSettings) =
        NativeBridge.nSetReverb(handle, index, settings.enabled, reverbValues(settings))

    override fun setInstrumentParams(index: Int, instrument: Instrument) =
        NativeBridge.nSetInstrumentParams(handle, index, paramInts(instrument), paramFloats(instrument))

    override fun setMaster(volume: Float, limiter: Boolean) = NativeBridge.nSetMaster(handle, volume, limiter)

    override fun meters(count: Int): MeterFrame {
        val n = count.coerceIn(0, MAX_INSTRUMENTS)
        val out = FloatArray(n * 3 + 2)
        NativeBridge.nMeters(handle, out, n)
        return MeterFrame(
            FloatArray(n) { out[it * 3] },
            FloatArray(n) { out[it * 3 + 1] },
            FloatArray(n) { out[it * 3 + 2] },
            out[n * 3],
            out[n * 3 + 1],
        )
    }

    override fun trigger(index: Int, velocity: Float) = NativeBridge.nTrigger(handle, index, velocity)

    override fun midiMessage(status: Int, data1: Int, data2: Int, timestampNs: Long) =
        NativeBridge.nMidi(handle, status, data1, data2, timestampNs)

    override fun setMidiSettings(settings: MidiSettings) =
        NativeBridge.nSetMidiConfig(handle, settings.channel, settings.clockSync, settings.transportFollow, settings.syncOffsetMs)

    override fun render(request: RenderRequest): Int = NativeBridge.nRender(
        handle, request.path, request.sampleRate, request.format.bits,
        if (request.mode == PlaybackMode.SONG) 1 else 0, request.loops, request.tailSeconds,
        request.includeMetronome, request.stemsDirectory,
    )

    override fun renderProgress(): Float = NativeBridge.nRenderProgress(handle)

    override fun cancelRender() = NativeBridge.nCancelRender(handle)

    override fun pollLogs(): List<EngineLogLine> {
        val out = ArrayList<EngineLogLine>()
        while (out.size < 200) {
            val line = NativeBridge.nPollLog() ?: break
            val parts = line.split('\t', limit = 3)
            if (parts.size == 3) out += EngineLogLine(parts[0].toIntOrNull() ?: 1, parts[1], parts[2])
        }
        return out
    }

    private val audioInfoBuffer = DoubleArray(5)

    override fun audioInfo(): AudioInfo? {
        if (handle == 0L) return null
        NativeBridge.nAudioInfo(handle, audioInfoBuffer)
        val b = audioInfoBuffer
        if (b[0] <= 0.0) return null
        return AudioInfo(b[0].toInt(), b[1].toInt(), b[2].toInt(), b[3].toInt(), b[4])
    }

    override fun setInterpolation(mode: Interpolation) = NativeBridge.nSetInterpolation(handle, mode.ordinal)

    override fun sampleOverview(path: String, buckets: Int, edit: org.hydrogenoid.core.model.SampleEdit?): SampleOverview? {
        val loops = if (edit == null) IntArray(0) else intArrayOf(
            when (edit.mode) { "reverse" -> 1; "pingpong" -> 2; else -> 0 }, edit.startFrame, edit.loopFrame, edit.endFrame, edit.loops,
        )
        val raw = NativeBridge.nSampleOverview(
            path, buckets, loops,
            edit?.volumeEnvelope.orEmpty().flatMap { listOf(it.first, it.second) }.toIntArray(),
            edit?.panEnvelope.orEmpty().flatMap { listOf(it.first, it.second) }.toIntArray(),
        ) ?: return null
        val n = (raw.size - 2) / 2
        return SampleOverview(raw[0].toInt(), raw[1].toInt(), FloatArray(n) { raw[2 + 2 * it] }, FloatArray(n) { raw[3 + 2 * it] })
    }

    override fun setBufferFrames(frames: Int): Boolean = handle != 0L && NativeBridge.nSetBufferFrames(handle, frames)

    override fun outputDevices(): List<String> = if (handle == 0L) emptyList() else NativeBridge.nOutputDevices(handle).toList()

    override fun setOutputDevice(name: String): Boolean = handle != 0L && NativeBridge.nSetOutputDevice(handle, name)

    private val statsBuffer = LongArray(8)

    override fun stats(): EngineStats? {
        if (handle == 0L) return null
        NativeBridge.nStats(handle, statsBuffer)
        val b = statsBuffer
        return EngineStats(b[0], b[1], b[2], b[3], b[4], b[5] / 1000f, b[6].toInt(), b[7])
    }

    /** Libère les objets rendus par le fil audio (à appeler régulièrement). */
    fun collect() = NativeBridge.nCollect(handle)

    private fun paramInts(i: Instrument) = intArrayOf(
        if (i.applyVelocity) 1 else 0,
        if (i.filterActive) 1 else 0,
        i.muteGroup,
        if (i.isStopNote) 1 else 0,
        i.sampleSelection.ordinal,
        i.midiOutNote,
    )

    private fun paramFloats(i: Instrument) = floatArrayOf(
        i.gain, i.pitchOffset, i.randomPitchFactor, i.filterCutoff, i.filterResonance,
        i.attack.toFloat(), i.decay.toFloat(), i.sustain, i.release.toFloat(),
    )

    private fun compressorValues(c: CompressorSettings) =
        floatArrayOf(c.thresholdDb, c.ratio, c.attackMs, c.releaseMs, c.kneeDb, c.makeupDb)

    private fun reverbValues(r: ReverbSettings) =
        floatArrayOf(r.roomSize, r.damping, r.wet, r.dry, r.width, r.preDelayMs)
}
