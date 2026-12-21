package org.hydrogenoid.core.format

import org.hydrogenoid.core.model.Instrument
import org.hydrogenoid.core.model.Note
import org.hydrogenoid.core.model.Pattern
import org.hydrogenoid.core.model.PlaybackMode
import org.hydrogenoid.core.model.Song
import org.hydrogenoid.core.model.TICKS_PER_BAR
import org.hydrogenoid.core.model.TICKS_PER_QUARTER
import org.hydrogenoid.core.model.TempoMarker
import org.hydrogenoid.core.model.VelocityAutomation
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** Événement d'un fichier MIDI standard (temps absolu en ticks du fichier). */
data class MidiEvent(
    val tick: Long,
    val status: Int,
    val data1: Int = 0,
    val data2: Int = 0,
    /** Type de méta-événement (0x51 tempo…), -1 pour un message MIDI ou sysex. */
    val metaType: Int = -1,
    val data: ByteArray = ByteArray(0),
) {
    val isNoteOn: Boolean get() = metaType < 0 && (status and 0xF0) == 0x90 && data2 > 0
    val isNoteOff: Boolean get() = metaType < 0 && ((status and 0xF0) == 0x80 || ((status and 0xF0) == 0x90 && data2 == 0))
    val channel: Int get() = status and 0x0F
}

data class MidiTrack(val events: List<MidiEvent>) {
    val name: String
        get() = events.firstOrNull { it.metaType == 0x03 }?.data?.decodeToString() ?: ""
}

data class MidiFileData(val format: Int, val division: Int, val tracks: List<MidiTrack>)

class MidiFormatException(message: String) : Exception(message)

object MidiFileReader {

    fun read(bytes: ByteArray): MidiFileData {
        val r = Reader(bytes)
        // Some files start with a RIFF "RMID" wrapper.
        if (r.peekAscii(4) == "RIFF") {
            val idx = indexOf(bytes, "MThd".encodeToByteArray())
            if (idx < 0) throw MidiFormatException("Fichier RMID sans en-tête MThd")
            r.pos = idx
        }
        if (r.ascii(4) != "MThd") throw MidiFormatException("Ce n'est pas un fichier MIDI (en-tête MThd absent)")
        val headerLength = r.u32()
        val format = r.u16()
        val trackCount = r.u16()
        val division = r.u16()
        r.skip(headerLength - 6)
        if (division and 0x8000 != 0) {
            throw MidiFormatException("Division temporelle SMPTE non prise en charge")
        }
        val tracks = mutableListOf<MidiTrack>()
        while (tracks.size < trackCount && r.remaining() >= 8) {
            val id = r.ascii(4)
            // Longueur sur 32 bits non signés : jamais convertie telle quelle en Int (fichier abîmé).
            val length = r.u32()
            if (id != "MTrk") {
                r.skip(length)
                continue
            }
            val end = (r.pos + length.coerceAtMost(r.remaining().toLong())).toInt()
            tracks += readTrack(r, end)
            r.pos = end
        }
        return MidiFileData(format, if (division == 0) 96 else division, tracks)
    }

    private fun readTrack(r: Reader, end: Int): MidiTrack {
        val events = mutableListOf<MidiEvent>()
        var tick = 0L
        var running = 0
        while (r.pos < end) {
            tick += r.varLen()
            if (r.pos >= end) break
            var status = r.u8()
            when {
                status == 0xFF -> {
                    val type = r.u8()
                    val len = r.varLen().toInt()
                    val data = r.bytes(len)
                    events += MidiEvent(tick, 0xFF, metaType = type, data = data)
                    if (type == 0x2F) break
                }
                status == 0xF0 || status == 0xF7 -> {
                    val len = r.varLen().toInt()
                    events += MidiEvent(tick, status, data = r.bytes(len))
                    running = 0
                }
                else -> {
                    var first: Int
                    if (status < 0x80) {
                        // Running status: this byte is already the first data byte.
                        if (running == 0) continue
                        first = status
                        status = running
                    } else {
                        running = status
                        first = r.u8()
                    }
                    val type = status and 0xF0
                    val second = if (type == 0xC0 || type == 0xD0) 0 else r.u8()
                    events += MidiEvent(tick, status, first and 0x7F, second and 0x7F)
                }
            }
        }
        return MidiTrack(events)
    }

    private fun indexOf(haystack: ByteArray, needle: ByteArray): Int {
        outer@ for (i in 0..haystack.size - needle.size) {
            for (j in needle.indices) if (haystack[i + j] != needle[j]) continue@outer
            return i
        }
        return -1
    }

    private class Reader(val b: ByteArray) {
        var pos = 0
        fun remaining() = b.size - pos
        /** Saute [n] octets, sans jamais sortir du fichier. */
        fun skip(n: Long) {
            pos = (pos + n.coerceIn(0L, remaining().toLong())).toInt()
        }
        fun u8(): Int {
            if (pos >= b.size) throw MidiFormatException("Fichier MIDI tronqué")
            return b[pos++].toInt() and 0xFF
        }
        fun u16(): Int = (u8() shl 8) or u8()
        fun u32(): Long = (u16().toLong() shl 16) or u16().toLong()
        fun ascii(n: Int): String = bytes(n).decodeToString()
        fun peekAscii(n: Int): String = if (pos + n <= b.size) b.copyOfRange(pos, pos + n).decodeToString() else ""
        fun bytes(n: Int): ByteArray {
            val count = n.coerceIn(0, b.size - pos)
            val out = b.copyOfRange(pos, pos + count)
            pos += count
            return out
        }
        fun varLen(): Long {
            var value = 0L
            repeat(4) {
                val c = u8()
                value = (value shl 7) or (c and 0x7F).toLong()
                if (c and 0x80 == 0) return value
            }
            return value
        }
    }
}

object MidiFileWriter {

    fun write(data: MidiFileData): ByteArray {
        val out = ByteBuilder()
        out.ascii("MThd")
        out.u32(6)
        out.u16(data.format)
        out.u16(data.tracks.size)
        out.u16(data.division)
        for (track in data.tracks) {
            val body = ByteBuilder()
            var last = 0L
            val events = track.events.sortedWith(compareBy<MidiEvent>({ it.tick }, { if (it.isNoteOff) 0 else 1 }))
            for (e in events) {
                body.varLen(e.tick - last)
                last = e.tick
                when {
                    e.metaType >= 0 -> {
                        body.u8(0xFF)
                        body.u8(e.metaType)
                        body.varLen(e.data.size.toLong())
                        body.bytes(e.data)
                    }
                    e.status == 0xF0 || e.status == 0xF7 -> {
                        body.u8(e.status)
                        body.varLen(e.data.size.toLong())
                        body.bytes(e.data)
                    }
                    else -> {
                        body.u8(e.status)
                        body.u8(e.data1 and 0x7F)
                        val type = e.status and 0xF0
                        if (type != 0xC0 && type != 0xD0) body.u8(e.data2 and 0x7F)
                    }
                }
            }
            if (events.lastOrNull()?.metaType != 0x2F) {
                body.varLen(0)
                body.u8(0xFF)
                body.u8(0x2F)
                body.u8(0)
            }
            out.ascii("MTrk")
            out.u32(body.size().toLong())
            out.bytes(body.toByteArray())
        }
        return out.toByteArray()
    }

    private class ByteBuilder {
        private var buf = ByteArray(1024)
        private var size = 0
        fun size() = size
        fun u8(v: Int) {
            if (size == buf.size) buf = buf.copyOf(buf.size * 2)
            buf[size++] = v.toByte()
        }
        fun u16(v: Int) {
            u8(v shr 8)
            u8(v)
        }
        fun u32(v: Long) {
            u16((v shr 16).toInt())
            u16(v.toInt())
        }
        fun ascii(s: String) = bytes(s.encodeToByteArray())
        fun bytes(b: ByteArray) = b.forEach { u8(it.toInt()) }
        fun varLen(value: Long) {
            var v = value.coerceAtLeast(0)
            val stack = IntArray(5)
            var n = 0
            stack[n++] = (v and 0x7F).toInt()
            v = v shr 7
            while (v > 0) {
                stack[n++] = ((v and 0x7F) or 0x80).toInt()
                v = v shr 7
            }
            while (n > 0) u8(stack[--n])
        }
        fun toByteArray(): ByteArray = buf.copyOf(size)
    }
}

/** Correspondance General MIDI percussions (canal 10) ↔ noms d'instruments. */
object GmDrums {
    val NAMES = mapOf(
        35 to "Acoustic Bass Drum", 36 to "Bass Drum 1", 37 to "Side Stick", 38 to "Acoustic Snare",
        39 to "Hand Clap", 40 to "Electric Snare", 41 to "Low Floor Tom", 42 to "Closed Hi-Hat",
        43 to "High Floor Tom", 44 to "Pedal Hi-Hat", 45 to "Low Tom", 46 to "Open Hi-Hat",
        47 to "Low-Mid Tom", 48 to "Hi-Mid Tom", 49 to "Crash Cymbal 1", 50 to "High Tom",
        51 to "Ride Cymbal 1", 52 to "Chinese Cymbal", 53 to "Ride Bell", 54 to "Tambourine",
        55 to "Splash Cymbal", 56 to "Cowbell", 57 to "Crash Cymbal 2", 58 to "Vibraslap",
        59 to "Ride Cymbal 2", 60 to "Hi Bongo", 61 to "Low Bongo", 62 to "Mute Hi Conga",
        63 to "Open Hi Conga", 64 to "Low Conga", 65 to "High Timbale", 66 to "Low Timbale",
        67 to "High Agogo", 68 to "Low Agogo", 69 to "Cabasa", 70 to "Maracas", 71 to "Short Whistle",
        72 to "Long Whistle", 73 to "Short Guiro", 74 to "Long Guiro", 75 to "Claves", 76 to "Hi Wood Block",
        77 to "Low Wood Block", 78 to "Mute Cuica", 79 to "Open Cuica", 80 to "Mute Triangle", 81 to "Open Triangle",
    )

    /** Mots-clés (minuscules) d'un nom d'instrument pour chaque note GM. */
    private val KEYWORDS: Map<Int, List<String>> = mapOf(
        35 to listOf("kick", "bass drum", "bd", "grosse"), 36 to listOf("kick", "bass drum", "bd", "grosse"),
        37 to listOf("stick", "rim"), 38 to listOf("snare", "caisse claire", "sd"), 39 to listOf("clap"),
        40 to listOf("snare", "sd"), 41 to listOf("floor", "tom low", "low tom", "tom 3", "tom3"),
        42 to listOf("closed", "hat closed", "hh closed", "chh", "hihat", "hi-hat", "hh"),
        43 to listOf("floor", "low tom", "tom low"), 44 to listOf("pedal", "foot"),
        45 to listOf("low tom", "tom low", "tom 2", "tom2", "mid tom"), 46 to listOf("open", "ohh"),
        47 to listOf("mid tom", "tom mid", "tom 2"), 48 to listOf("hi tom", "high tom", "tom hi", "tom 1", "tom1", "mid tom"),
        49 to listOf("crash"), 50 to listOf("hi tom", "high tom", "tom hi", "tom 1"), 51 to listOf("ride"),
        52 to listOf("china", "chinese"), 53 to listOf("bell", "ride bell"), 54 to listOf("tamb"),
        55 to listOf("splash"), 56 to listOf("cowbell", "cow"), 57 to listOf("crash"), 59 to listOf("ride"),
        60 to listOf("bongo"), 61 to listOf("bongo"), 62 to listOf("conga"), 63 to listOf("conga"), 64 to listOf("conga"),
        69 to listOf("cabasa", "shaker"), 70 to listOf("maraca", "shaker"), 75 to listOf("clave"),
        76 to listOf("block"), 77 to listOf("block"),
    )

    /** Instrument le plus probable pour une note : midiOutNote identique, sinon par nom. */
    fun instrumentFor(note: Int, instruments: List<Instrument>): Instrument? {
        instruments.firstOrNull { it.midiOutNote == note }?.let { return it }
        val keywords = KEYWORDS[note] ?: return null
        for (k in keywords) {
            instruments.firstOrNull { it.name.lowercase().contains(k) }?.let { return it }
        }
        return null
    }
}

data class MidiImportResult(val song: Song, val importedNotes: Int, val skippedNotes: Int, val unmappedNotes: Set<Int>)

object MidiSongConverter {

    private const val SMF_TPQN = 192   // comme Hydrogen (SMF.cpp)
    private const val DRUM_CHANNEL = 9
    private const val DEFAULT_NOTE_LENGTH = 12   // ticks Hydrogen

    /**
     * Exporte la chanson (mode chanson : la séquence ; mode pattern : les
     * patterns sélectionnés, [loops] fois) en MIDI standard.
     * [multiTrack] : format 1 avec une piste par instrument, sinon format 0.
     */
    fun export(song: Song, multiTrack: Boolean, mode: PlaybackMode = PlaybackMode.SONG,
               selection: List<Int> = emptyList(), loops: Int = 1): ByteArray {
        val factor = SMF_TPQN / TICKS_PER_QUARTER   // 4
        val columns: List<List<Int>> = if (mode == PlaybackMode.SONG) song.sequence
        else List(loops.coerceAtLeast(1)) { selection }

        val conductor = mutableListOf<MidiEvent>()
        conductor += meta(0, 0x03, song.name.encodeToByteArray())
        if (song.author.isNotBlank()) conductor += meta(0, 0x02, song.author.encodeToByteArray())
        conductor += tempo(0, song.bpm)

        val perInstrument = linkedMapOf<Int, MutableList<MidiEvent>>()
        var columnStart = 0L
        var lastSignature: Pair<Int, Int>? = null
        for ((columnIndex, column) in columns.withIndex()) {
            val patterns = column.mapNotNull { song.patterns.getOrNull(it) }
            val columnLength = patterns.maxOfOrNull { it.length } ?: TICKS_PER_BAR
            val signature = patterns.maxByOrNull { it.length }?.let { it.numerator to it.denominator } ?: (4 to 4)
            if (signature != lastSignature) {
                conductor += timeSignature(columnStart * factor, signature.first, signature.second)
                lastSignature = signature
            }
            if (mode == PlaybackMode.SONG && song.isTimelineActivated) {
                song.tempoMarkers.firstOrNull { it.column == columnIndex }?.let {
                    conductor += tempo(columnStart * factor, it.bpm)
                }
            }
            for (p in patterns) {
                for (n in p.notes) {
                    if (n.position >= p.length || n.noteOff) continue
                    val inst = song.instruments.firstOrNull { it.id == n.instrumentId } ?: continue
                    val channel = if (inst.midiOutChannel in 0..15) inst.midiOutChannel else DRUM_CHANNEL
                    val key = (inst.midiOutNote + n.octave * 12 + n.key).coerceIn(0, 127)
                    // Comme Hydrogen (SMF.cpp) : 127 × vélocité × automation du mode chanson, tronqué ;
                    // borné à 127 (Hydrogen écrit alors une valeur invalide, 129 par exemple).
                    val automation = if (mode == PlaybackMode.SONG) {
                        VelocityAutomation.valueAt(song.velocityAutomation, columnIndex + n.position.toFloat() / columnLength)
                    } else 1f
                    val velocity = (127.0 * n.velocity * automation + 1e-4).toInt().coerceIn(1, 127)
                    val length = (if (n.length > 0) n.length else DEFAULT_NOTE_LENGTH).toLong()
                    val start = (columnStart + n.position) * factor
                    val events = perInstrument.getOrPut(inst.id) {
                        mutableListOf(meta(0, 0x03, inst.name.encodeToByteArray()))
                    }
                    events += MidiEvent(start, 0x90 or channel, key, velocity)
                    events += MidiEvent(start + length * factor, 0x80 or channel, key, 64)
                }
            }
            columnStart += columnLength
        }

        val tracks = if (multiTrack) {
            listOf(MidiTrack(conductor)) + perInstrument.values.map { MidiTrack(it) }
        } else {
            val merged = conductor + perInstrument.values.flatten().filter { it.metaType != 0x03 }
            listOf(MidiTrack(merged))
        }
        return MidiFileWriter.write(MidiFileData(if (multiTrack) 1 else 0, SMF_TPQN, tracks))
    }

    /**
     * Importe un fichier MIDI : chaque mesure devient un pattern (les mesures
     * identiques réutilisent le même pattern) et la séquence reproduit le morceau.
     * Les notes sont associées aux instruments de [base] (note MIDI, puis nom GM).
     */
    fun import(bytes: ByteArray, base: Song, namePrefix: String = "MIDI"): MidiImportResult {
        val midi = MidiFileReader.read(bytes)
        val all = midi.tracks.flatMap { it.events }.sortedBy { it.tick }
        val toTicks = { t: Long -> (t * TICKS_PER_QUARTER.toDouble() / midi.division).roundToLong() }

        val tempos = all.filter { it.metaType == 0x51 && it.data.size >= 3 }
        val firstBpm = tempos.firstOrNull()?.let { tempoToBpm(it.data) } ?: base.bpm
        val signature = all.firstOrNull { it.metaType == 0x58 && it.data.size >= 2 }?.let {
            val num = it.data[0].toInt() and 0xFF
            val den = 1 shl (it.data[1].toInt() and 0xFF)
            num to den
        } ?: (4 to 4)
        val barLength = (signature.first * TICKS_PER_BAR / signature.second.coerceAtLeast(1)).coerceAtLeast(12)

        // Notes : priorité au canal 10 s'il est utilisé, sinon tous les canaux.
        val noteOns = all.filter { it.isNoteOn }
        val drumOnly = noteOns.filter { it.channel == DRUM_CHANNEL }
        val used = drumOnly.ifEmpty { noteOns }

        val unmapped = mutableSetOf<Int>()
        var skipped = 0
        val notesByBar = mutableMapOf<Long, MutableList<Note>>()
        for (e in used) {
            val inst = GmDrums.instrumentFor(e.data1, base.instruments)
            if (inst == null) {
                unmapped += e.data1
                skipped++
                continue
            }
            val tick = toTicks(e.tick)
            val bar = tick / barLength
            val position = (tick - bar * barLength).toInt()
            notesByBar.getOrPut(bar) { mutableListOf() } += Note(
                position = position,
                instrumentId = inst.id,
                velocity = (e.data2 / 127f).coerceIn(0f, 1f),
            )
        }

        val lastBar = notesByBar.keys.maxOrNull() ?: -1L
        val patterns = mutableListOf<Pattern>()
        val signatureToIndex = mutableMapOf<List<Note>, Int>()
        val sequence = mutableListOf<List<Int>>()
        for (bar in 0..lastBar) {
            val notes = (notesByBar[bar] ?: emptyList<Note>())
                .distinctBy { it.position to it.instrumentId }
                .sortedWith(compareBy({ it.position }, { it.instrumentId }))
            if (notes.isEmpty()) {
                sequence += emptyList<Int>()
                continue
            }
            val index = signatureToIndex.getOrPut(notes) {
                patterns += Pattern(
                    name = "$namePrefix ${patterns.size + 1}",
                    length = barLength,
                    denominator = signature.second,
                    notes = notes,
                )
                patterns.size - 1
            }
            sequence += listOf(index)
        }

        // Changements de tempo → marqueurs de la timeline (à la mesure).
        val markers = tempos.drop(1).map {
            TempoMarker(column = (toTicks(it.tick) / barLength).toInt(), bpm = tempoToBpm(it.data))
        }.distinctBy { it.column }

        val song = base.copy(
            bpm = firstBpm,
            patterns = patterns,
            sequence = sequence,
            virtualPatterns = emptyMap(),
            tempoMarkers = markers,
            isTimelineActivated = markers.isNotEmpty(),
            mode = PlaybackMode.SONG,
        )
        val imported = notesByBar.values.sumOf { it.size }
        return MidiImportResult(song, imported, skipped, unmapped)
    }

    private fun tempoToBpm(data: ByteArray): Float {
        val us = ((data[0].toInt() and 0xFF) shl 16) or ((data[1].toInt() and 0xFF) shl 8) or (data[2].toInt() and 0xFF)
        return if (us > 0) (60_000_000.0 / us).toFloat().coerceIn(10f, 400f) else 120f
    }

    private fun meta(tick: Long, type: Int, data: ByteArray) = MidiEvent(tick, 0xFF, metaType = type, data = data)

    private fun tempo(tick: Long, bpm: Float): MidiEvent {
        val us = (60_000_000.0 / bpm.coerceIn(10f, 400f)).roundToInt()
        return meta(tick, 0x51, byteArrayOf((us shr 16).toByte(), (us shr 8).toByte(), us.toByte()))
    }

    private fun timeSignature(tick: Long, numerator: Int, denominator: Int): MidiEvent {
        var power = 0
        while ((1 shl power) < denominator && power < 7) power++
        return meta(tick, 0x58, byteArrayOf(numerator.toByte(), power.toByte(), 24, 8))
    }
}
