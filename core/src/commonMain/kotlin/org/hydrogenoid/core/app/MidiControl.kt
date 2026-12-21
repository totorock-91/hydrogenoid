package org.hydrogenoid.core.app

import org.hydrogenoid.core.format.GmDrums
import org.hydrogenoid.core.model.Instrument
import kotlin.concurrent.Volatile
import kotlin.math.roundToInt
import kotlin.time.TimeSource

/** Ce que fait un pad du contrôleur (DR-101) : jouer son son, ou piloter l'appli. */
enum class PadAction(val label: String, val short: String) {
    SOUND("Son du pad", ""),
    PLAY_PAUSE("Lecture / pause", "▶ / ❚❚"),
    STOP("Arrêt (retour au début)", "■ Arrêt"),
    RECORD("Enregistrement", "● Enreg."),
    TAP_TEMPO("Tap tempo", "TAP"),
    METRONOME("Métronome", "Métronome"),
    NEXT_PATTERN("Pattern suivant", "Pattern +"),
    PREVIOUS_PATTERN("Pattern précédent", "Pattern −"),
    /** Joue le pattern associé au pad ([PadMap.patterns]), comme « select and play pattern » d'Hydrogen. */
    SELECT_PATTERN("Jouer un pattern choisi", "▸ Pattern"),
}

/**
 * Correspondance entre les 16 pads du contrôleur et ceux de l'écran Pads :
 * le pad n de la DR-101 joue le pad n de l'écran (pad 1 en bas à gauche),
 * quelle que soit la note MIDI qu'il envoie (carte « Type-1…6 » ou « User Map »
 * de la DR-101). Les notes sont apprises en frappant les pads dans l'ordre.
 */
data class PadMap(
    /** Note MIDI de chaque pad (index 0 = pad 1), -1 si pas encore apprise. */
    val notes: List<Int> = List(PAD_COUNT) { -1 },
    val actions: List<PadAction> = List(PAD_COUNT) { PadAction.SOUND },
    /** Carte apprise utilisée ; sinon note MIDI de l'instrument, comme Hydrogen. */
    val enabled: Boolean = false,
    /** Pattern joué par chaque pad dont l'action est [PadAction.SELECT_PATTERN] (-1 : aucun). */
    val patterns: List<Int> = List(PAD_COUNT) { -1 },
) {
    val learnedCount: Int get() = notes.count { it >= 0 }

    fun withNote(pad: Int, note: Int): PadMap {
        // Une note ne peut désigner qu'un pad : elle est retirée de l'ancien.
        val updated = notes.mapIndexed { i, n -> if (i == pad) note else if (n == note) -1 else n }
        return copy(notes = updated)
    }

    fun withAction(pad: Int, action: PadAction): PadMap = copy(actions = actions.mapIndexed { i, a -> if (i == pad) action else a })

    fun withPattern(pad: Int, pattern: Int): PadMap = copy(
        actions = actions.mapIndexed { i, a -> if (i == pad) PadAction.SELECT_PATTERN else a },
        patterns = patterns.mapIndexed { i, p -> if (i == pad) pattern else p },
    )

    fun serializeNotes(): String = notes.joinToString(",")
    fun serializeActions(): String = actions.joinToString(",") { it.name }
    fun serializePatterns(): String = patterns.joinToString(",")

    companion object {
        const val PAD_COUNT = 16

        fun parse(notes: String?, actions: String?, enabled: String?, patterns: String? = null): PadMap {
            val n = notes?.split(',')?.map { it.trim().toIntOrNull()?.takeIf { v -> v in 0..127 } ?: -1 }
                ?.takeIf { it.size == PAD_COUNT } ?: List(PAD_COUNT) { -1 }
            val a = actions?.split(',')?.map { s -> PadAction.entries.firstOrNull { it.name == s.trim() } ?: PadAction.SOUND }
                ?.takeIf { it.size == PAD_COUNT } ?: List(PAD_COUNT) { PadAction.SOUND }
            val p = patterns?.split(',')?.map { it.trim().toIntOrNull()?.takeIf { v -> v >= 0 } ?: -1 }
                ?.takeIf { it.size == PAD_COUNT } ?: List(PAD_COUNT) { -1 }
            return PadMap(n, a, enabled == "true" && n.any { it >= 0 }, p)
        }
    }
}

/** Apprentissage en cours des pads du contrôleur : on attend la frappe du pad [pad]. */
data class PadLearnState(val pad: Int, val previous: PadMap, val lastNote: Int = -1)

/** Destination d'une note MIDI entrante. */
sealed interface MidiTarget {
    /** [pad] : pad de l'écran à faire clignoter (-1 s'il n'est pas affiché). */
    data class Sound(val instrument: Int, val pad: Int) : MidiTarget
    data class Action(val action: PadAction, val pad: Int) : MidiTarget
    data object Unmapped : MidiTarget
}

/**
 * Table figée note -> destination, reconstruite par l'interface et lue par le
 * fil MIDI sans verrou (objet immuable publié par une référence volatile).
 */
class MidiRouting private constructor(
    private val targets: Array<MidiTarget>,
    /** -1 = tous les canaux, sinon 0..15. */
    val channel: Int,
) {
    fun accepts(channel: Int): Boolean = this.channel < 0 || this.channel == channel

    fun target(note: Int): MidiTarget = if (note in 0..127) targets[note] else MidiTarget.Unmapped

    companion object {
        val EMPTY = MidiRouting(Array(128) { MidiTarget.Unmapped }, -1)

        /** Règle d'Hydrogen : instrument dont la note MIDI est [note], sinon note - 36. */
        fun hydrogenInstrument(instruments: List<Instrument>, note: Int): Int {
            val byNote = instruments.indexOfFirst { it.midiOutNote == note }
            if (byNote >= 0) return byNote
            val idx = note - 36
            return if (idx in instruments.indices) idx else -1
        }

        fun build(instruments: List<Instrument>, padMap: PadMap, padPage: Int, channel: Int): MidiRouting {
            val pageStart = padPage * PadMap.PAD_COUNT
            val targets = Array<MidiTarget>(128) { note ->
                val instrument = hydrogenInstrument(instruments, note)
                if (instrument < 0) MidiTarget.Unmapped
                else MidiTarget.Sound(instrument, (instrument - pageStart).takeIf { it in 0 until PadMap.PAD_COUNT } ?: -1)
            }
            if (padMap.enabled) {
                for ((pad, note) in padMap.notes.withIndex()) {
                    if (note !in 0..127) continue
                    val action = padMap.actions[pad]
                    targets[note] = when {
                        action != PadAction.SOUND -> MidiTarget.Action(action, pad)
                        pageStart + pad < instruments.size -> MidiTarget.Sound(pageStart + pad, pad)
                        else -> MidiTarget.Unmapped
                    }
                }
            }
            return MidiRouting(targets, channel)
        }
    }
}

/** Un message reçu, décodé pour le moniteur MIDI. */
data class MidiEventView(val timeMs: Long, val text: String)

data class MidiMonitorState(
    val events: List<MidiEventView> = emptyList(),
    val notes: Int = 0,
    val distinctNotes: List<Int> = emptyList(),
    val channels: List<Int> = emptyList(),
    val clockPulses: Long = 0,
    /** Horloge reçue dans la dernière seconde. */
    val clockRunning: Boolean = false,
    val clockBpm: Float? = null,
    val startStop: Int = 0,
    val other: Int = 0,
)

/**
 * Moniteur MIDI : décode les messages pour l'affichage et mesure l'horloge
 * MIDI (24 impulsions par noire). Les impulsions d'horloge sont comptées sur
 * le fil MIDI (un seul écrivain, champs volatils) ; le reste est mis à jour
 * sur le fil de l'interface.
 */
class MidiMonitor {
    private val mono = TimeSource.Monotonic.markNow()

    fun nowNs(): Long = mono.elapsedNow().inWholeNanoseconds

    @Volatile var clockPulses = 0L
        private set
    @Volatile private var lastClockNs = 0L
    @Volatile private var windowStartNs = 0L
    @Volatile private var windowPulses = 0
    @Volatile var clockBpm: Float? = null
        private set

    /** Appelé par le fil MIDI à chaque impulsion d'horloge (0xF8). */
    fun clockPulse() {
        val now = nowNs()
        if (now - lastClockNs > 500_000_000L || windowStartNs == 0L) {
            // Reprise après un silence : nouvelle fenêtre de mesure.
            windowStartNs = now
            windowPulses = 0
        } else {
            windowPulses++
            val elapsed = now - windowStartNs
            // Moyenne sur au moins une noire (24 impulsions), fenêtre glissante de 4 noires.
            if (windowPulses >= 24 && elapsed > 0) {
                clockBpm = (60e9 * windowPulses / (24.0 * elapsed)).toFloat()
                if (windowPulses >= 96) {
                    windowStartNs = now
                    windowPulses = 0
                }
            }
        }
        lastClockNs = now
        clockPulses++
    }

    fun clockRunning(): Boolean = lastClockNs != 0L && nowNs() - lastClockNs < 1_000_000_000L

    // ---- fil de l'interface
    private val events = ArrayDeque<MidiEventView>()
    private var notes = 0
    private val distinct = mutableSetOf<Int>()
    private val channels = mutableSetOf<Int>()
    private var startStop = 0
    private var other = 0

    fun add(timeMs: Long, text: String) {
        events.addFirst(MidiEventView(timeMs, text))
        while (events.size > MAX_EVENTS) events.removeLast()
    }

    fun countNote(note: Int, channel: Int) {
        notes++
        distinct += note
        channels += channel + 1
    }

    fun countStartStop() { startStop++ }
    fun countOther() { other++ }

    fun reset() {
        events.clear()
        notes = 0
        distinct.clear()
        channels.clear()
        startStop = 0
        other = 0
        clockPulses = 0
        clockBpm = null
        lastClockNs = 0
        windowStartNs = 0
        windowPulses = 0
    }

    fun snapshot(): MidiMonitorState = MidiMonitorState(
        events = events.toList(), notes = notes, distinctNotes = distinct.sorted(), channels = channels.sorted(),
        clockPulses = clockPulses, clockRunning = clockRunning(), clockBpm = clockBpm, startStop = startStop, other = other,
    )

    companion object {
        const val MAX_EVENTS = 40

        fun noteName(note: Int): String = GmDrums.NAMES[note]?.let { "$note ($it)" } ?: note.toString()

        /** Texte d'un message MIDI (statut + données), hors horloge. */
        fun describe(status: Int, d1: Int, d2: Int): String {
            val channel = (status and 0x0F) + 1
            return when (status and 0xF0) {
                0x90 -> if (d2 > 0) "Note ${noteName(d1)}, vélocité $d2, canal $channel" else "Fin de note $d1, canal $channel"
                0x80 -> "Fin de note $d1, canal $channel"
                0xA0 -> "Pression polyphonique note $d1 = $d2, canal $channel"
                0xB0 -> "Contrôleur (CC) $d1 = $d2, canal $channel"
                0xC0 -> "Changement de programme ${d1 + 1}, canal $channel"
                0xD0 -> "Pression $d1, canal $channel"
                0xE0 -> "Pitch bend ${(d2 shl 7) or d1}, canal $channel"
                else -> when (status) {
                    0xFA -> "Start"
                    0xFB -> "Continue"
                    0xFC -> "Stop"
                    0xF2 -> "Position (SPP) ${(d2 shl 7) or d1} doubles-croches"
                    0xF3 -> "Choix de morceau ${d1 + 1}"
                    0xF6 -> "Demande d'accord"
                    0xFE -> "Active sensing"
                    0xFF -> "Réinitialisation"
                    else -> "Message 0x${status.toString(16).uppercase()}"
                }
            }
        }

        fun formatBpm(bpm: Float): String = ((bpm * 10).roundToInt() / 10f).toString().replace('.', ',')
    }
}

/** Nom de fichier court pour le TASCAM DP-008EX : 8 lettres ou chiffres au plus. */
object RecorderNames {
    private val accents = mapOf(
        'à' to 'A', 'â' to 'A', 'ä' to 'A', 'á' to 'A', 'ç' to 'C', 'é' to 'E', 'è' to 'E', 'ê' to 'E', 'ë' to 'E',
        'î' to 'I', 'ï' to 'I', 'í' to 'I', 'ô' to 'O', 'ö' to 'O', 'ó' to 'O', 'ù' to 'U', 'û' to 'U', 'ü' to 'U',
        'ú' to 'U', 'ÿ' to 'Y', 'ñ' to 'N',
    )

    /** « Démo Hydrogenoid » -> « DEMOHYDR ». */
    fun shortName(name: String, fallback: String = "BATTERIE"): String {
        val sb = StringBuilder()
        for (c in name) {
            if (sb.length >= 8) break
            val upper = accents[c.lowercaseChar()] ?: c.uppercaseChar()
            if (upper in 'A'..'Z' || upper in '0'..'9') sb.append(upper)
        }
        return sb.toString().ifEmpty { fallback }
    }
}

/** Placement d'une frappe enregistrée en direct dans le pattern. */
object LiveRecording {
    /**
     * Tick de la note pour une frappe à [rawTick] (position de lecture dans la colonne) :
     * au plus proche multiple de [gridTicks] (1 = au tick près, sans quantification), ramené
     * dans le pattern : une frappe juste avant la fin du cycle tombe sur le premier temps.
     */
    fun position(rawTick: Double, patternLength: Int, gridTicks: Int): Int {
        val length = patternLength.coerceAtLeast(1)
        val step = gridTicks.coerceAtLeast(1)
        val snapped = kotlin.math.round(rawTick / step).toLong() * step
        return (((snapped % length) + length) % length).toInt()
    }
}

