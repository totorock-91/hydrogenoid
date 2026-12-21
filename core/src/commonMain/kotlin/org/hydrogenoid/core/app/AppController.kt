package org.hydrogenoid.core.app

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.hydrogenoid.core.engine.AudioEngine
import org.hydrogenoid.core.engine.AudioInfo
import org.hydrogenoid.core.model.SampleEdit
import org.hydrogenoid.core.engine.SampleOverview
import org.hydrogenoid.core.engine.Interpolation
import org.hydrogenoid.core.engine.EngineStats
import org.hydrogenoid.core.engine.ExportFormat
import org.hydrogenoid.core.engine.MeterFrame
import org.hydrogenoid.core.engine.MidiSettings
import org.hydrogenoid.core.engine.RenderRequest
import org.hydrogenoid.core.engine.TransportState
import org.hydrogenoid.core.format.H2PatternFormat
import org.hydrogenoid.core.format.H2SongFormat
import org.hydrogenoid.core.format.MidiSongConverter
import org.hydrogenoid.core.format.PatternFile
import org.hydrogenoid.core.log.Log
import org.hydrogenoid.core.log.SessionLogStore
import org.hydrogenoid.core.model.CompressorSettings
import org.hydrogenoid.core.model.Instrument
import org.hydrogenoid.core.model.Note
import org.hydrogenoid.core.model.Pattern
import org.hydrogenoid.core.model.PatternModeKind
import org.hydrogenoid.core.model.PlaybackMode
import org.hydrogenoid.core.model.ReverbSettings
import org.hydrogenoid.core.model.Song
import org.hydrogenoid.core.model.TICKS_PER_BAR
import kotlin.concurrent.Volatile
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Réglages de l'export WAV. Fréquences proposées : 44,1 kHz (défaut, seule
 * acceptée par l'import de piste du TASCAM DP-008EX) et 48 kHz ; 16 bits.
 */
data class ExportSettings(
    val sampleRate: Int = 44100,
    val format: ExportFormat = ExportFormat.PCM16,
    val tailSeconds: Float = 3f,
    val loops: Int = 1,
    val includeMetronome: Boolean = false,
) {
    companion object {
        val SAMPLE_RATES = listOf(44100, 48000)
    }
}

/** Pad de l'écran à faire clignoter (frappe reçue du contrôleur MIDI). */
data class PadFlash(val pad: Int, val velocity: Float, val serial: Long)

enum class BusyKind { LOADING, EXPORT, DOWNLOAD }

data class AppState(
    val song: Song = Song(),
    val songPath: String? = null,
    val modified: Boolean = false,
    val selectedPattern: Int = 0,
    val selectedInstrument: Int = 0,
    /** Mode pattern « empilé » : patterns joués ensemble. */
    val stackedPatterns: Set<Int> = emptySet(),
    val resolution: GridResolution = GridResolution.SIXTEENTH,
    val metronomeOn: Boolean = false,
    val metronomeVolume: Float = 0.5f,
    val recording: Boolean = false,
    val kits: List<KitInfo> = emptyList(),
    val missingSamples: List<String> = emptyList(),
    val message: String? = null,
    val busy: String? = null,
    val progress: Float? = null,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val audioOk: Boolean = false,
    val audioDescription: String = "",
    val midiSettings: MidiSettings = MidiSettings(),
    val midiInputs: List<MidiDeviceInfo> = emptyList(),
    val midiConnected: String? = null,
    val midiLearn: Boolean = false,
    val exportSettings: ExportSettings = ExportSettings(),
    /** Connexion automatique de la DR-101 (ou d'une autre entrée MIDI) dès son branchement. */
    val midiAutoConnect: Boolean = true,
    /** Page de 16 pads affichée (et jouée par les pads de la DR-101). */
    val padPage: Int = 0,
    val padMap: PadMap = PadMap(),
    val padLearn: PadLearnState? = null,
    val busyKind: BusyKind? = null,
    val onlineKits: OnlineKitIndex? = null,
    val onlineKitsLoading: Boolean = false,
    val onlineKitsError: String? = null,
    /** Patterns et chansons partagés par les utilisateurs d'Hydrogen. */
    val onlineLibrary: OnlineLibrary? = null,
    val onlineLibraryLoading: Boolean = false,
    val onlineLibraryError: String? = null,
    /** Adresse du pattern ou de la chanson en cours de téléchargement. */
    val onlineLibraryDownloading: String? = null,
    val logVerbose: Boolean = false,
    /** Mesures de décompte avant la lecture quand l'enregistrement est armé (0 à 2). */
    val countInBars: Int = 1,
    /** Écran maintenu allumé pendant la lecture (Android). */
    val keepScreenOn: Boolean = true,
    /** Prise en direct calée sur la grille de l'éditeur (sinon au tick près, comme Hydrogen sans quantification). */
    val recordQuantize: Boolean = true,
    /** Tampon de sortie demandé en trames (0 = automatique). */
    val audioBufferFrames: Int = 0,
    /** PC : périphérique de sortie choisi ("" = celui du système). */
    val audioDevice: String = "",
    /** PC : périphériques de sortie disponibles. */
    val outputDevices: List<String> = emptyList(),
    /** Interpolation des notes transposées ou rééchantillonnées (linéaire : comme Hydrogen). */
    val interpolation: Interpolation = Interpolation.LINEAR,
) {
    val pattern: Pattern? get() = song.patterns.getOrNull(selectedPattern)
    val instrument: Instrument? get() = song.instruments.getOrNull(selectedInstrument)
}

/**
 * Contrôleur de l'application, commun à Android et au PC : il détient l'état
 * (chanson, sélection, réglages), applique les éditions avec annuler/rétablir,
 * tient le moteur audio à jour et orchestre imports et exports.
 * Toutes les méthodes publiques s'appellent depuis le fil de l'interface.
 */
class AppController(
    private val engine: AudioEngine,
    private val kits: KitRepository,
    private val storage: Storage,
    val platform: PlatformServices,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val autosavePath: String,
    /** Kits publiés sur hydrogen-music.org (null : fonction absente, ex. tests). */
    private val onlineKitService: OnlineKitService? = null,
    /** Journal de session de la plate-forme (écran « Journal »), ou null. */
    val logStore: SessionLogStore? = null,
    /** Patterns et chansons en ligne (par défaut : le même service que les kits). */
    private val onlineLibraryService: OnlineLibraryService? = onlineKitService as? OnlineLibraryService,
) {
    /** Écritures des réglages une par une, dans l'ordre. */
    private val settingsIo = io.limitedParallelism(1)

    private val _state = MutableStateFlow(AppState())
    val state: StateFlow<AppState> = _state.asStateFlow()

    private val _transport = MutableStateFlow(TransportState())
    val transport: StateFlow<TransportState> = _transport.asStateFlow()

    private val _meters = MutableStateFlow<MeterFrame?>(null)
    val meters: StateFlow<MeterFrame?> = _meters.asStateFlow()

    private data class Snapshot(val song: Song, val selectedPattern: Int, val key: String?, val time: Long)

    private val undoStack = ArrayDeque<Snapshot>()
    private val redoStack = ArrayDeque<Snapshot>()
    private var pollJob: Job? = null
    private var autosaveJob: Job? = null
    private var pendingSongSync: Job? = null
    private var metersEnabled = false
    private var tapTimes = mutableListOf<Long>()
    private var clock: () -> Long = { 0L }

    // ---- MIDI (lu par le fil MIDI : références immuables, champs volatils)
    @Volatile private var midiRouting: MidiRouting = MidiRouting.EMPTY
    @Volatile private var padLearnActive = false
    @Volatile private var midiLearnActive = false
    private val monitor = MidiMonitor()
    private val _midiMonitor = MutableStateFlow(MidiMonitorState())
    /** Moniteur MIDI (messages reçus, horloge), rafraîchi quatre fois par seconde. */
    val midiMonitor: StateFlow<MidiMonitorState> = _midiMonitor.asStateFlow()
    private val _audioInfo = MutableStateFlow<AudioInfo?>(null)
    /** Sortie audio : tampons et latence estimée (rafraîchi toutes les 2 s). */
    val audioInfo: StateFlow<AudioInfo?> = _audioInfo.asStateFlow()
    private val _audioXruns = MutableStateFlow(-1L)
    /** Décrochages de la sortie audio depuis le lancement (-1 si inconnu). */
    val audioXruns: StateFlow<Long> = _audioXruns.asStateFlow()
    private val _padFlash = MutableStateFlow<PadFlash?>(null)
    /** Dernière frappe reçue du contrôleur, pour faire clignoter le pad à l'écran. */
    val padFlash: StateFlow<PadFlash?> = _padFlash.asStateFlow()
    private var flashSerial = 0L
    private var connectedMidiId: String? = null
    private var knownMidiIds: Set<String>? = null
    private var firstNoteLogged = false
    private var clockWasRunning = false
    private var lastStats: EngineStats? = null
    private var lastCpuWarningMs = -60_000L
    private var rememberedMidiName: String = ""

    val song: Song get() = _state.value.song

    // =================================================================== cycle de vie

    /** [nowMs] : horloge monotone en millisecondes (tap tempo, regroupement des annulations). */
    fun start(nowMs: () -> Long) {
        clock = nowMs
        val settings = runCatching { storage.loadSettings() }.getOrDefault(emptyMap())
        applySettings(settings)
        engine.setInterpolation(_state.value.interpolation)
        // Réglages de la sortie appliqués avant son ouverture.
        _state.value.audioBufferFrames.takeIf { it > 0 }?.let { engine.setBufferFrames(it) }
        _state.value.audioDevice.takeIf { it.isNotEmpty() }?.let { engine.setOutputDevice(it) }
        val ok = engine.start()
        refreshAudioInfo()
        _state.update { it.copy(audioOk = ok, audioDescription = engine.description()) }
        drainEngineLog()
        if (ok) {
            Log.i("audio", "Sortie audio prête : ${engine.description()}")
        } else {
            Log.e("audio", "La sortie audio n'a pas pu démarrer : ${engine.description()}")
            message("La sortie audio n'a pas pu démarrer : ${engine.description()}")
        }
        val st = _state.value
        Log.i(
            "app",
            "Réglages : export ${st.exportSettings.sampleRate} Hz ${st.exportSettings.format.bits} bits ; MIDI canal " +
                (if (st.midiSettings.channel < 0) "tous" else "${st.midiSettings.channel + 1}") +
                ", horloge ${if (st.midiSettings.clockSync) "suivie" else "ignorée"}, connexion auto ${if (st.midiAutoConnect) "oui" else "non"}" +
                ", entrée mémorisée « ${rememberedMidiName.ifEmpty { "aucune" }} » ; pads DR-101 : " +
                (if (st.padMap.enabled) "${st.padMap.learnedCount} appris" else "notes des instruments") +
                "${if (st.logVerbose) " ; journal détaillé" else ""}",
        )

        scope.launch {
            val kitList = withContext(io) { kits.list() }
            _state.update { it.copy(kits = kitList) }
            Log.i("kit", "Kits disponibles (${kitList.size}) : ${kitList.joinToString { it.name }}")
            val restored = withContext(io) { restoreSession(settings) }
            if (restored == null) {
                val defaultKit = kitList.firstOrNull { it.name == DEFAULT_KIT } ?: kitList.firstOrNull()
                val kit = defaultKit?.let { k -> withContext(io) { runCatching { kits.load(k.directory) }.getOrNull() } }
                Log.i("fichier", "Nouvelle chanson avec le kit « ${kit?.name ?: "aucun"} »")
                setSong(SongEdits.newSong(kit), path = null, modified = false)
            } else {
                Log.i("fichier", "Session reprise : « ${restored.first.name} » (${restored.second ?: "non enregistrée"}${if (restored.third) ", modifiée" else ""})")
                setSong(restored.first, restored.second, restored.third)
            }
            platform.watchMidiDevices { refreshMidiInputs() }
            refreshMidiInputs()
        }
        pollJob = scope.launch {
            var lastPlaying = false
            var counter = 0
            while (isActive) {
                val t = engine.transport()
                _transport.value = t
                if (t.playing != lastPlaying) {
                    lastPlaying = t.playing
                    platform.keepScreenOn(t.playing && _state.value.keepScreenOn)
                    platform.playbackChanged(t.playing)
                }
                if (metersEnabled && counter % 2 == 0) {
                    _meters.value = engine.meters(song.instruments.size)
                }
                if (counter % 8 == 0) publishMonitor()
                if (counter % 15 == 0) drainEngineLog()
                if (counter % 60 == 0) checkEngineStats()
                counter++
                delay(33)
            }
        }
    }

    fun dispose() {
        pollJob?.cancel()
        platform.playbackChanged(false)
        autosaveNow()
        platform.closeMidiInputs()
        engine.stop()
        drainEngineLog()
        checkEngineStats()
        engine.release()
        Log.i("app", "Application fermée")
    }

    /** Android : l'appli passe en arrière-plan (le système peut alors la fermer). */
    fun onBackground() {
        Log.i("app", "Appli en arrière-plan${if (_transport.value.playing) " (lecture en cours)" else ""}")
        flushAutosave()
        logStore?.flush()
    }

    fun onForeground() {
        Log.i("app", "Appli au premier plan")
    }

    /** Erreur inattendue d'une tâche de fond : consignée et signalée au lieu de fermer l'appli. */
    fun reportInternalError(error: Throwable) {
        Log.e("app", "Erreur interne", error)
        _state.update { it.copy(busy = null, progress = null, busyKind = null, message = "Erreur interne (consignée dans le journal) : ${error.message ?: error::class.simpleName}") }
    }

    // ============================================================== diagnostics du moteur

    private fun drainEngineLog() {
        for (line in runCatching { engine.pollLogs() }.getOrDefault(emptyList())) {
            when (line.level) {
                0 -> Log.d(line.tag) { line.message }
                1 -> Log.i(line.tag, line.message)
                2 -> Log.w(line.tag, line.message)
                else -> Log.e(line.tag, line.message)
            }
        }
    }

    /** Signale dans le journal les problèmes que le fil audio ne peut pas raconter lui-même. */
    private fun refreshAudioInfo() {
        val info = runCatching { engine.audioInfo() }.getOrNull()
            ?.let { it.copy(latencyMs = (it.latencyMs * 2).roundToInt() / 2.0) }   // au demi-milliseconde : pas de rafraîchissement inutile
        if (info != _audioInfo.value) _audioInfo.value = info
    }

    private fun checkEngineStats() {
        refreshAudioInfo()
        val now = runCatching { engine.stats() }.getOrNull() ?: return
        if (now.xruns != _audioXruns.value) _audioXruns.value = now.xruns
        val before = lastStats
        lastStats = now
        if (before == null) return
        val problems = buildList {
            if (now.xruns > before.xruns && before.xruns >= 0) add("décrochages audio (xruns) +${now.xruns - before.xruns} (total ${now.xruns})")
            if (now.voicesStolen > before.voicesStolen) add("voix coupées faute de polyphonie +${now.voicesStolen - before.voicesStolen}")
            if (now.commandsDropped > before.commandsDropped) add("commandes perdues +${now.commandsDropped - before.commandsDropped} (fil audio arrêté ?)")
            if (now.midiDropped > before.midiDropped) add("messages MIDI perdus +${now.midiDropped - before.midiDropped}")
            if (now.notesDropped > before.notesDropped) add("notes du séquenceur perdues +${now.notesDropped - before.notesDropped}")
            if (now.logDropped > before.logDropped) add("messages du moteur perdus +${now.logDropped - before.logDropped}")
        }
        if (problems.isNotEmpty()) {
            Log.w("audio", "Moteur : ${problems.joinToString(" ; ")} (charge CPU max ${(now.peakCpuLoad * 100).roundToInt()} %, tampon ${now.bufferFrames} trames)")
        } else if (now.peakCpuLoad > 0.8f && clock() - lastCpuWarningMs > 30_000) {
            // Au plus une alerte toutes les 30 s : le journal reste lisible.
            lastCpuWarningMs = clock()
            Log.w("audio", "Charge CPU élevée du fil audio : ${(now.peakCpuLoad * 100).roundToInt()} % (tampon ${now.bufferFrames} trames)")
        } else {
            Log.d("audio") { "Charge CPU max ${(now.peakCpuLoad * 100).roundToInt()} %, xruns ${now.xruns}" }
        }
    }

    fun setMetersEnabled(enabled: Boolean) {
        metersEnabled = enabled
    }

    fun consumeMessage() = _state.update { it.copy(message = null) }

    private fun message(text: String) {
        Log.i("ui", "Message affiché : $text")
        _state.update { it.copy(message = text) }
    }

    // ================================================================= chanson / sync

    /** Change à chaque chanson chargée (nouvelle, ouverte) ; fil principal seulement. */
    private var songGeneration = 0

    private suspend fun setSong(song: Song, path: String?, modified: Boolean) {
        songGeneration++
        undoStack.clear()
        redoStack.clear()
        val selected = 0
        _state.update {
            it.copy(
                song = song, songPath = path, modified = modified, selectedPattern = selected,
                selectedInstrument = 0, stackedPatterns = emptySet(), canUndo = false, canRedo = false,
            )
        }
        engine.stopTransport(rewind = true)
        Log.i("fichier", "Chanson « ${song.name} » : ${song.patterns.size} patterns, ${song.sequence.size} colonnes, ${song.instruments.size} instruments (kit « ${song.instruments.firstOrNull()?.drumkitName ?: "?"} »), ${formatBpmLog(song.bpm)} BPM")
        rebuildMidiRouting()
        reloadInstruments()
        syncSong()
        syncPlayback()
    }

    private fun formatBpmLog(bpm: Float) = ((bpm * 100).roundToInt() / 100f).toString()

    /** Recharge les échantillons (changement de kit ou d'instruments). */
    private suspend fun reloadInstruments() {
        val s = song
        val path = _state.value.songPath
        _state.update { it.copy(busy = "Chargement des échantillons…", busyKind = BusyKind.LOADING) }
        // Volume des composants du kit (componentList d'Hydrogen) appliqué au gain des composants.
        val forEngine = s.instruments.map { inst ->
            inst.copy(components = inst.components.map { c ->
                c.copy(gain = c.gain * (s.components.firstOrNull { it.id == c.componentId }?.volume ?: 1f))
            })
        }
        val report = withContext(io) {
            runCatching {
                engine.loadInstruments(forEngine) { inst, ci, li ->
                    inst.components.getOrNull(ci)?.layers?.getOrNull(li)?.let { kits.resolveSample(inst, it, path) }
                }
            }
        }
        _state.update { it.copy(busy = null, busyKind = null) }
        drainEngineLog()
        report.onSuccess { r ->
            _state.update { it.copy(missingSamples = r.missingSamples) }
            Log.i("kit", "Échantillons chargés : ${r.loadedLayers} couches, ${r.missingSamples.size} manquantes")
            if (r.missingSamples.isNotEmpty()) {
                Log.w("kit", "Échantillons introuvables : ${r.missingSamples.take(12).joinToString(" ; ")}${if (r.missingSamples.size > 12) " ; …" else ""}")
                val kitName = s.instruments.firstOrNull()?.drumkitName ?: "?"
                val online = _state.value.onlineKits?.kits?.firstOrNull {
                    it.name.equals(kitName, ignoreCase = true) || it.folderName.equals(kitName, ignoreCase = true)
                }
                message(
                    "${r.missingSamples.size} échantillon(s) introuvable(s) — kit « $kitName » non installé ?" +
                        if (online != null) " Il est disponible dans Kit › Kits en ligne." else "",
                )
            }
        }.onFailure {
            Log.e("kit", "Erreur de chargement des échantillons", it)
            message("Erreur de chargement des échantillons : ${it.message}")
        }
        syncMixer()
    }

    private fun syncSong() {
        pendingSongSync?.cancel()
        pendingSongSync = null
        engine.loadSong(song)
    }

    private fun syncMixer() {
        val s = song
        s.instruments.forEachIndexed { i, inst -> engine.setMix(i, inst.volume, inst.pan, inst.isMuted, inst.isSoloed) }
        engine.setMaster(s.volume, s.masterLimiter)
    }

    private fun syncPlayback() {
        val st = _state.value
        val s = st.song
        engine.setMode(s.mode)
        engine.setLoop(s.loopEnabled)
        engine.setMetronome(st.metronomeOn, s.metronomeVolume)
        engine.setGroove(s.swingFactor, s.humanizeTime, s.humanizeVelocity)
        engine.setBpm(s.bpm)
        syncSelection(immediate = true)
    }

    private fun playingSelection(st: AppState = _state.value): List<Int> =
        if (st.song.patternModeKind == PatternModeKind.STACKED && st.stackedPatterns.isNotEmpty()) {
            st.stackedPatterns.filter { it in st.song.patterns.indices }.sorted()
        } else {
            listOf(st.selectedPattern).filter { it in st.song.patterns.indices }
        }

    private fun syncSelection(immediate: Boolean) {
        engine.setPatternSelection(playingSelection(), immediate)
    }

    /**
     * Applique une édition de la chanson avec annulation. [key] regroupe les
     * éditions continues (glissement d'un fader) en une seule étape.
     */
    private fun edit(key: String? = null, syncEngine: Boolean = true, transform: (Song) -> Song) {
        val before = _state.value
        val after = transform(before.song)
        if (after == before.song) return
        val now = clock()
        val last = undoStack.lastOrNull()
        if (key == null || last == null || last.key != key || now - last.time > 1500) {
            undoStack.addLast(Snapshot(before.song, before.selectedPattern, key, now))
            if (undoStack.size > MAX_UNDO) undoStack.removeFirst()
        }
        redoStack.clear()
        _state.update {
            it.copy(
                song = after, modified = true, canUndo = undoStack.isNotEmpty(), canRedo = false,
                selectedPattern = it.selectedPattern.coerceIn(0, (after.patterns.size - 1).coerceAtLeast(0)),
                selectedInstrument = it.selectedInstrument.coerceIn(0, (after.instruments.size - 1).coerceAtLeast(0)),
            )
        }
        if (syncEngine) syncSong()
        if (after.instruments !== before.song.instruments) rebuildMidiRouting()
        scheduleAutosave()
    }

    fun undo() = restoreFrom(undoStack, redoStack)

    fun redo() = restoreFrom(redoStack, undoStack)

    private fun restoreFrom(from: ArrayDeque<Snapshot>, to: ArrayDeque<Snapshot>) {
        val snap = from.removeLastOrNull() ?: return
        val cur = _state.value
        to.addLast(Snapshot(cur.song, cur.selectedPattern, null, clock()))
        val instrumentsChanged = cur.song.instruments.map { it.components } != snap.song.instruments.map { it.components }
        _state.update {
            it.copy(
                song = snap.song, selectedPattern = snap.selectedPattern.coerceIn(0, (snap.song.patterns.size - 1).coerceAtLeast(0)),
                modified = true, canUndo = undoStack.isNotEmpty(), canRedo = redoStack.isNotEmpty(),
            )
        }
        if (instrumentsChanged) scope.launch { reloadInstruments() } else syncMixer()
        rebuildMidiRouting()
        syncSong()
        syncPlayback()
        scheduleAutosave()
    }

    // =========================================================================== transport

    fun togglePlay() {
        if (_transport.value.playing) {
            Log.i("transport", "Pause")
            engine.stopTransport(rewind = false)
        } else {
            // Décompte seulement pour une prise (enregistrement armé) : à l'écoute ou vers
            // l'enregistreur, les clics ne doivent pas s'entendre.
            val countIn = if (_state.value.recording) _state.value.countInBars else 0
            Log.i(
                "transport",
                "Lecture (${if (song.mode == PlaybackMode.SONG) "chanson" else "pattern « ${_state.value.pattern?.name} »"}, " +
                    "${formatBpmLog(song.bpm)} BPM${if (countIn > 0) ", décompte de $countIn mesure(s)" else ""})",
            )
            syncSelection(immediate = true)
            engine.play(countIn)
        }
    }

    fun stop() {
        Log.i("transport", "Arrêt")
        engine.stopTransport(rewind = true)
        if (_state.value.recording) _state.update { it.copy(recording = false) }
    }

    fun setMode(mode: PlaybackMode) {
        Log.i("transport", "Mode ${if (mode == PlaybackMode.SONG) "chanson" else "pattern"}")
        edit(syncEngine = false) { it.copy(mode = mode) }
        engine.setMode(mode)
        if (mode == PlaybackMode.SONG && song.sequence.isEmpty()) message("La séquence est vide : ajoute des patterns dans l'éditeur de chanson.")
    }

    fun setBpm(bpm: Float) {
        val v = (bpm * 100f).roundToInt() / 100f
        edit(key = "bpm", syncEngine = false) { it.copy(bpm = v.coerceIn(20f, 400f)) }
        engine.setBpm(song.bpm)
    }

    /** Tempo tapé : moyenne des derniers intervalles. */
    fun tapTempo() {
        val now = clock()
        if (tapTimes.isNotEmpty() && now - tapTimes.last() > 2000) tapTimes.clear()
        tapTimes.add(now)
        if (tapTimes.size > 6) tapTimes.removeAt(0)
        if (tapTimes.size >= 2) {
            val intervals = tapTimes.zipWithNext { a, b -> b - a }
            val avg = intervals.average()
            if (avg > 0) setBpm((60000.0 / avg).toFloat())
        }
    }

    fun toggleLoop() {
        edit(syncEngine = false) { it.copy(loopEnabled = !it.loopEnabled) }
        engine.setLoop(song.loopEnabled)
    }

    fun toggleMetronome() {
        _state.update { it.copy(metronomeOn = !it.metronomeOn) }
        engine.setMetronome(_state.value.metronomeOn, song.metronomeVolume)
        saveSettings()
    }

    fun setMetronomeVolume(volume: Float) {
        edit(key = "metronome", syncEngine = false) { it.copy(metronomeVolume = volume.coerceIn(0f, 1.5f)) }
        engine.setMetronome(_state.value.metronomeOn, song.metronomeVolume)
    }

    fun locateColumn(column: Int) {
        var tick = 0L
        for (c in 0 until column.coerceAtMost(song.sequence.size)) tick += song.columnLength(c)
        engine.locate(tick)
    }

    fun setGroove(swing: Float? = null, humanizeTime: Float? = null, humanizeVelocity: Float? = null) {
        edit(key = "groove", syncEngine = false) {
            it.copy(
                swingFactor = (swing ?: it.swingFactor).coerceIn(0f, 1f),
                humanizeTime = (humanizeTime ?: it.humanizeTime).coerceIn(0f, 1f),
                humanizeVelocity = (humanizeVelocity ?: it.humanizeVelocity).coerceIn(0f, 1f),
            )
        }
        engine.setGroove(song.swingFactor, song.humanizeTime, song.humanizeVelocity)
    }

    // ============================================================================ patterns

    fun selectPattern(index: Int) {
        if (index !in song.patterns.indices) return
        _state.update { it.copy(selectedPattern = index) }
        // En lecture, Hydrogen change de pattern à la fin du pattern en cours.
        syncSelection(immediate = !_transport.value.playing)
    }

    fun setPatternModeKind(kind: PatternModeKind) {
        edit(syncEngine = false) { it.copy(patternModeKind = kind) }
        if (kind == PatternModeKind.STACKED && _state.value.stackedPatterns.isEmpty()) {
            _state.update { it.copy(stackedPatterns = setOf(it.selectedPattern)) }
        }
        syncSelection(immediate = !_transport.value.playing)
    }

    fun toggleStacked(index: Int) {
        _state.update {
            val set = it.stackedPatterns.toMutableSet()
            if (!set.add(index)) set.remove(index)
            it.copy(stackedPatterns = set)
        }
        syncSelection(immediate = false)
    }

    fun setResolution(resolution: GridResolution) {
        _state.update { it.copy(resolution = resolution) }
        saveSettings()
    }

    private fun editPattern(index: Int = _state.value.selectedPattern, key: String? = null, transform: (Pattern) -> Pattern) {
        edit(key) { s -> s.patterns.getOrNull(index)?.let { SongEdits.replacePattern(s, index, transform(it)) } ?: s }
    }

    /** Clic dans la grille : ajoute ou retire la note (vélocité par défaut 0.8 comme Hydrogen). */
    fun toggleNote(instrumentIndex: Int, position: Int, velocity: Float = 0.8f) {
        val inst = song.instruments.getOrNull(instrumentIndex) ?: return
        val pattern = _state.value.pattern ?: return
        val had = SongEdits.noteAt(pattern, position, inst.id) != null
        editPattern { SongEdits.toggleNote(it, position, inst.id, velocity) }
        if (!had && !_transport.value.playing) engine.trigger(instrumentIndex, velocity)
    }

    fun updateNote(old: Note, new: Note, key: String? = "note") {
        editPattern(key = key) { SongEdits.updateNote(it, old, new) }
    }

    fun deleteNote(note: Note) = editPattern { it.copy(notes = it.notes - note) }

    fun clearPattern() = editPattern { it.copy(notes = emptyList()) }

    fun clearInstrumentRow(instrumentIndex: Int) {
        val id = song.instruments.getOrNull(instrumentIndex)?.id ?: return
        editPattern { SongEdits.clearInstrument(it, id) }
    }

    fun fillInstrumentRow(instrumentIndex: Int, everyTicks: Int) {
        val id = song.instruments.getOrNull(instrumentIndex)?.id ?: return
        editPattern { SongEdits.fill(it, id, everyTicks) }
    }

    fun quantizePattern() = editPattern { SongEdits.quantize(it, _state.value.resolution.ticks) }

    fun setPatternSize(numerator: Int, denominator: Int) {
        val den = denominator.coerceIn(1, 32)
        val length = (numerator.coerceIn(1, 64) * TICKS_PER_BAR / den)
        editPattern { SongEdits.resize(it, length, den) }
        syncSelection(immediate = true)
    }

    fun renamePattern(index: Int, name: String) {
        val clean = name.trim().ifEmpty { return }
        if (song.patterns.withIndex().any { it.index != index && it.value.name == clean }) {
            message("Un pattern s'appelle déjà « $clean ».")
            return
        }
        editPattern(index) { it.copy(name = clean) }
    }

    fun setPatternInfo(index: Int, info: String, category: String) = editPattern(index) { it.copy(info = info, category = category) }

    fun addPattern() {
        var newIndex = 0
        val current = _state.value.pattern
        edit { s ->
            val (ns, i) = SongEdits.addPattern(s, "Pattern", current?.length ?: TICKS_PER_BAR, current?.denominator ?: 4)
            newIndex = i
            ns
        }
        selectPattern(newIndex)
    }

    fun duplicatePattern(index: Int = _state.value.selectedPattern) {
        var newIndex = index
        edit { s -> SongEdits.duplicatePattern(s, index).also { newIndex = it.second }.first }
        selectPattern(newIndex)
    }

    fun deletePattern(index: Int = _state.value.selectedPattern) {
        if (song.patterns.size <= 1) {
            message("Il faut garder au moins un pattern.")
            return
        }
        edit { SongEdits.deletePattern(it, index) }
        _state.update { st -> st.copy(stackedPatterns = st.stackedPatterns.filter { it != index }.map { if (it > index) it - 1 else it }.toSet()) }
        selectPattern(_state.value.selectedPattern.coerceAtMost(song.patterns.size - 1))
    }

    fun movePattern(from: Int, to: Int) {
        edit { SongEdits.movePattern(it, from, to) }
        if (_state.value.selectedPattern == from) _state.update { it.copy(selectedPattern = to) }
    }

    // ============================================================================ chanson

    fun toggleCell(column: Int, patternIndex: Int) = edit { SongEdits.toggleCell(it, column, patternIndex) }

    fun setCell(column: Int, patternIndex: Int, on: Boolean) = edit(key = "paint") { SongEdits.setCell(it, column, patternIndex, on) }

    fun insertColumn(at: Int) = edit { SongEdits.insertColumn(it, at) }

    fun deleteColumn(at: Int) = edit { SongEdits.deleteColumn(it, at) }

    fun duplicateColumn(at: Int) = edit { SongEdits.duplicateColumn(it, at) }

    fun setTempoMarker(column: Int, bpm: Float?) = edit { SongEdits.setTempoMarker(it, column, bpm) }

    fun setTimelineActive(active: Boolean) = edit { it.copy(isTimelineActivated = active) }

    fun setSongInfo(name: String, author: String, notes: String, license: String) =
        edit(syncEngine = false) { it.copy(name = name.ifBlank { "Sans titre" }, author = author, notes = notes, license = license) }

    // ============================================================================ mixeur

    fun selectInstrument(index: Int) {
        if (index in song.instruments.indices) _state.update { it.copy(selectedInstrument = index) }
    }

    private fun editMix(index: Int, key: String?, transform: (Instrument) -> Instrument) {
        edit(key = key?.let { "$it:$index" }, syncEngine = false) { SongEdits.updateInstrument(it, index, transform) }
        val inst = song.instruments.getOrNull(index) ?: return
        engine.setMix(index, inst.volume, inst.pan, inst.isMuted, inst.isSoloed)
    }

    fun setVolume(index: Int, volume: Float) = editMix(index, "volume") { it.copy(volume = volume.coerceIn(0f, 1.5f)) }

    fun setPan(index: Int, pan: Float) = editMix(index, "pan") { it.copy(pan = pan.coerceIn(-1f, 1f)) }

    fun toggleMute(index: Int) = editMix(index, null) { it.copy(isMuted = !it.isMuted) }

    fun toggleSolo(index: Int) = editMix(index, null) { it.copy(isSoloed = !it.isSoloed) }

    fun setCompressor(index: Int, settings: CompressorSettings) {
        edit(key = "comp:$index", syncEngine = false) { SongEdits.updateInstrument(it, index) { i -> i.copy(compressor = settings) } }
        engine.setCompressor(index, settings)
    }

    fun setReverb(index: Int, settings: ReverbSettings) {
        edit(key = "rev:$index", syncEngine = false) { SongEdits.updateInstrument(it, index) { i -> i.copy(reverb = settings) } }
        engine.setReverb(index, settings)
    }

    /** Réglages de son de l'instrument (ADSR, hauteur, filtre, groupe…). */
    fun updateInstrument(index: Int, key: String? = "instrument", transform: (Instrument) -> Instrument) {
        edit(key = key?.let { "$it:$index" }, syncEngine = false) { SongEdits.updateInstrument(it, index, transform) }
        song.instruments.getOrNull(index)?.let { engine.setInstrumentParams(index, it) }
    }

    // ======================================================== éditeur d'échantillons

    /** Forme d'onde d'une couche, d'origine ou après [edit]. Suspend : décodage hors du fil de l'interface. */
    suspend fun layerOverview(instrument: Int, component: Int, layer: Int, edit: SampleEdit?, buckets: Int = 420): SampleOverview? {
        val inst = song.instruments.getOrNull(instrument) ?: return null
        val l = inst.components.getOrNull(component)?.layers?.getOrNull(layer) ?: return null
        val songPath = _state.value.songPath
        return withContext(io) {
            val path = kits.resolveSample(inst, l, songPath) ?: return@withContext null
            runCatching { engine.sampleOverview(path, buckets, edit) }.getOrNull()
        }
    }

    /**
     * Réglages de l'éditeur d'échantillons d'une couche (null ou défauts : aucun), comme dans
     * Hydrogen ; annulable, échantillons rechargés.
     */
    fun setLayerEdit(instrument: Int, component: Int, layer: Int, edit: SampleEdit?) {
        val clean = edit?.takeIf { it.copy(isModified = false) != SampleEdit() }?.copy(isModified = true)
        edit(key = "layer-edit:$instrument:$component:$layer", syncEngine = false) { s ->
            SongEdits.updateInstrument(s, instrument) { inst ->
                inst.copy(components = inst.components.mapIndexed { ci, c ->
                    if (ci != component) c else c.copy(layers = c.layers.mapIndexed { li, l -> if (li != layer) l else l.copy(sampleEdit = clean) })
                })
            }
        }
        val name = song.instruments.getOrNull(instrument)?.name ?: "?"
        Log.i("kit", if (clean == null) "« $name » : réglages d'échantillon retirés" else
            "« $name » : échantillon édité (${clean.mode}, ${clean.startFrame}–${clean.endFrame}, boucle ${clean.loopFrame} ×${clean.loops}, enveloppes ${clean.volumeEnvelope.size}/${clean.panEnvelope.size})")
        scope.launch { reloadInstruments() }
    }

    /** Fait entendre une couche : l'instrument joué à une vélocité au milieu de la plage de la couche. */
    fun previewLayer(instrument: Int, component: Int, layer: Int) {
        val l = song.instruments.getOrNull(instrument)?.components?.getOrNull(component)?.layers?.getOrNull(layer) ?: return
        engine.trigger(instrument, ((l.minVelocity + l.maxVelocity) / 2f).coerceIn(0.01f, 1f))
    }

    fun renameInstrument(index: Int, name: String) {
        val clean = name.trim().ifEmpty { return }
        edit(syncEngine = false) { SongEdits.updateInstrument(it, index) { i -> i.copy(name = clean) } }
    }

    fun setMasterVolume(volume: Float) {
        edit(key = "master", syncEngine = false) { it.copy(volume = volume.coerceIn(0f, 1.5f)) }
        engine.setMaster(song.volume, song.masterLimiter)
    }

    fun setMasterLimiter(on: Boolean) {
        edit(syncEngine = false) { it.copy(masterLimiter = on) }
        engine.setMaster(song.volume, song.masterLimiter)
    }

    /** Écoute d'un instrument (pads, liste d'instruments). */
    fun preview(index: Int, velocity: Float = 0.8f) = engine.trigger(index, velocity)

    // ================================================================ jeu en direct, enregistrement

    fun toggleRecording() {
        val on = !_state.value.recording
        Log.i("transport", if (on) "Enregistrement en direct activé" else "Enregistrement en direct arrêté")
        if (on) {
            // Une seule étape d'annulation pour toute la prise.
            val st = _state.value
            undoStack.addLast(Snapshot(st.song, st.selectedPattern, "record", clock()))
            redoStack.clear()
            _state.update { it.copy(recording = true, canUndo = true, canRedo = false) }
        } else {
            _state.update { it.copy(recording = false) }
        }
    }

    /** Frappe sur un pad de l'application. */
    fun padHit(index: Int, velocity: Float) {
        engine.trigger(index, velocity)
        recordHit(index, velocity)
    }

    private fun recordHit(index: Int, velocity: Float) {
        val st = _state.value
        if (!st.recording) return
        val t = _transport.value.takeIf { it.playing } ?: engine.transport()
        if (!t.playing) return
        val inst = st.song.instruments.getOrNull(index) ?: return
        val patternIndex = if (t.mode == PlaybackMode.SONG) {
            val column = st.song.sequence.getOrNull(t.column) ?: return
            if (st.selectedPattern in column) st.selectedPattern else column.firstOrNull() ?: return
        } else {
            st.selectedPattern
        }
        val pattern = st.song.patterns.getOrNull(patternIndex) ?: return
        val step = if (st.recordQuantize) st.resolution.ticks.coerceAtLeast(1) else 1
        val raw = t.tickInColumn
        val position = LiveRecording.position(raw, pattern.length, step)
        val note = Note(position = position, instrumentId = inst.id, velocity = velocity.coerceIn(0.05f, 1f))
        val updated = SongEdits.putNote(pattern, note)
        val newSong = SongEdits.replacePattern(st.song, patternIndex, updated)
        _state.update { it.copy(song = newSong, modified = true) }
        // Note quantifiée en avant de la tête de lecture : on attend qu'elle soit
        // dépassée avant de recharger, sinon le séquenceur la rejouerait aussitôt.
        val ahead = position - (raw % pattern.length)
        pendingSongSync?.cancel()
        if (ahead in 0.0..(step.toDouble())) {
            val msPerTick = 60000.0 / (t.bpm.coerceAtLeast(1f) * 48.0)
            pendingSongSync = scope.launch {
                delay((ahead * msPerTick).toLong() + 30)
                engine.loadSong(song)
            }
        } else {
            engine.loadSong(newSong)
        }
        scheduleAutosave()
    }

    /** Frappe sur un pad de l'écran Pads (index dans la page affichée). */
    fun padPressed(pad: Int, velocity: Float) {
        val st = _state.value
        val action = if (st.padMap.enabled) st.padMap.actions.getOrNull(pad) else null
        if (action != null && action != PadAction.SOUND) {
            runPadAction(action, pad)
            return
        }
        val index = st.padPage * PadMap.PAD_COUNT + pad
        if (index !in st.song.instruments.indices) return
        selectInstrument(index)
        padHit(index, velocity)
    }

    /**
     * Message MIDI reçu (fil MIDI). Les notes sont routées ici (pads appris de la
     * DR-101, sinon note MIDI des instruments comme Hydrogen) et déclenchées tout
     * de suite dans le moteur ; horloge et transport vont au moteur ; moniteur,
     * enregistrement et journal sont traités ensuite sur le fil de l'interface.
     */
    fun onMidiMessage(status: Int, data1: Int, data2: Int, timestampNs: Long) {
        when {
            status == 0xF8 -> {
                monitor.clockPulse()
                engine.midiMessage(status, data1, data2, timestampNs)
            }
            status == 0xFE -> {}   // « active sensing » : signal de présence, ignoré
            status == 0xFA || status == 0xFB || status == 0xFC || status == 0xF2 -> {
                engine.midiMessage(status, data1, data2, timestampNs)
                scope.launch {
                    val text = MidiMonitor.describe(status, data1, data2)
                    monitor.countStartStop()
                    monitor.add(clock(), text)
                    Log.i("midi", "Reçu : $text")
                    _transport.value = engine.transport()
                }
            }
            (status and 0xF0) == 0x90 && data2 > 0 -> onMidiNoteOn(status and 0x0F, data1, data2)
            else -> scope.launch {
                val type = status and 0xF0
                if (type != 0x80 && type != 0x90) monitor.countOther()
                val text = MidiMonitor.describe(status, data1, data2)
                monitor.add(clock(), text)
                Log.d("midi") { "Reçu : $text" }
            }
        }
    }

    private fun onMidiNoteOn(channel: Int, note: Int, velocity: Int) {
        if (padLearnActive) {
            scope.launch { learnPadNote(note, channel, velocity) }
            return
        }
        val routing = midiRouting
        val accepted = routing.accepts(channel)
        val target = if (accepted) routing.target(note) else MidiTarget.Unmapped
        val v = velocity / 127f
        when (target) {
            is MidiTarget.Sound -> {
                engine.trigger(target.instrument, v)
                if (target.pad >= 0) _padFlash.value = PadFlash(target.pad, v, ++flashSerial)
            }
            is MidiTarget.Action -> _padFlash.value = PadFlash(target.pad, 1f, ++flashSerial)
            MidiTarget.Unmapped -> {}
        }
        scope.launch { afterMidiNote(channel, note, velocity, accepted, target) }
    }

    private fun afterMidiNote(channel: Int, note: Int, velocity: Int, accepted: Boolean, target: MidiTarget) {
        val st = _state.value
        val label = when (target) {
            is MidiTarget.Sound ->
                " → ${song.instruments.getOrNull(target.instrument)?.name ?: "?"}${if (target.pad >= 0) " (pad ${target.pad + 1})" else ""}"
            is MidiTarget.Action -> " → ${target.action.label} (pad ${target.pad + 1})"
            MidiTarget.Unmapped -> if (accepted) " → aucun instrument" else " → ignorée (filtre de canal)"
        }
        val text = MidiMonitor.describe(0x90 or channel, note, velocity) + label
        monitor.countNote(note, channel)
        monitor.add(clock(), text)
        if (!firstNoteLogged) {
            firstNoteLogged = true
            Log.i("midi", "Première note reçue de « ${st.midiConnected ?: "?"} » : $text")
        } else {
            Log.d("midi") { text }
        }
        if (st.midiLearn) {
            val index = st.selectedInstrument
            updateInstrument(index, key = null) { it.copy(midiOutNote = note) }
            setMidiLearn(false)
            message("Note MIDI $note associée à « ${song.instruments.getOrNull(index)?.name} ».")
            return
        }
        when (target) {
            is MidiTarget.Sound -> recordHit(target.instrument, velocity / 127f)
            is MidiTarget.Action -> runPadAction(target.action, target.pad)
            MidiTarget.Unmapped -> {}
        }
    }

    /** Même règle que Hydrogen : instrument dont la note MIDI est [note], sinon note - 36. */
    fun instrumentForNote(note: Int): Int = MidiRouting.hydrogenInstrument(song.instruments, note)

    fun setMidiLearn(on: Boolean) {
        midiLearnActive = on
        _state.update { it.copy(midiLearn = on) }
    }

    /** Action d'un pad du contrôleur ou de l'écran (pilotage de l'appli depuis la DR-101). */
    fun runPadAction(action: PadAction, pad: Int = -1) {
        val st = _state.value
        Log.i("midi", "Action de pad : ${action.label}${if (pad >= 0) " (pad ${pad + 1})" else ""}")
        when (action) {
            PadAction.SOUND -> {}
            PadAction.PLAY_PAUSE -> togglePlay()
            PadAction.STOP -> stop()
            PadAction.RECORD -> {
                toggleRecording()
                // Un seul pad pour lancer une prise : l'enregistrement démarre aussi la lecture.
                if (_state.value.recording && !_transport.value.playing) togglePlay()
            }
            PadAction.TAP_TEMPO -> tapTempo()
            PadAction.METRONOME -> toggleMetronome()
            PadAction.SELECT_PATTERN -> {
                val index = st.padMap.patterns.getOrNull(pad) ?: -1
                if (index !in st.song.patterns.indices) {
                    message("Aucun pattern associé à ce pad (Pads de la DR-101).")
                } else {
                    // Comme « select and play pattern » d'Hydrogen : en lecture, le changement
                    // se fait à la fin du pattern en cours ; à l'arrêt, la lecture démarre.
                    if (st.song.mode != PlaybackMode.PATTERN) setMode(PlaybackMode.PATTERN)
                    selectPattern(index)
                    if (!_transport.value.playing) togglePlay()
                }
            }
            PadAction.NEXT_PATTERN, PadAction.PREVIOUS_PATTERN -> {
                val count = st.song.patterns.size
                if (count > 0) {
                    val step = if (action == PadAction.NEXT_PATTERN) 1 else -1
                    selectPattern(((st.selectedPattern + step) % count + count) % count)
                }
            }
        }
    }

    // ========================================================= pads du contrôleur (DR-101)

    private fun rebuildMidiRouting() {
        val st = _state.value
        midiRouting = MidiRouting.build(st.song.instruments, st.padMap, st.padPage, st.midiSettings.channel)
    }

    fun setPadPage(page: Int) {
        val pages = ((song.instruments.size + PadMap.PAD_COUNT - 1) / PadMap.PAD_COUNT).coerceAtLeast(1)
        _state.update { it.copy(padPage = page.coerceIn(0, pages - 1)) }
        rebuildMidiRouting()
        saveSettings()
    }

    /** Apprentissage des pads : frapper les 16 pads de la DR-101 dans l'ordre de l'écran. */
    fun startPadLearn(fromPad: Int = 0) {
        val st = _state.value
        padLearnActive = true
        _state.update { it.copy(padLearn = PadLearnState(fromPad.coerceIn(0, PadMap.PAD_COUNT - 1), st.padLearn?.previous ?: st.padMap)) }
        Log.i("midi", "Apprentissage des pads lancé à partir du pad ${fromPad + 1} (entrée : ${st.midiConnected ?: "aucune connectée"})")
        if (st.midiConnected == null) message("Aucune entrée MIDI connectée : branchez la DR-101 (MIDI et synchronisation).")
    }

    fun padLearnSkip() {
        val learn = _state.value.padLearn ?: return
        if (learn.pad + 1 >= PadMap.PAD_COUNT) finishPadLearn(keep = true)
        else _state.update { it.copy(padLearn = learn.copy(pad = learn.pad + 1, lastNote = -1)) }
    }

    fun padLearnBack() {
        val learn = _state.value.padLearn ?: return
        _state.update { it.copy(padLearn = learn.copy(pad = (learn.pad - 1).coerceAtLeast(0), lastNote = -1)) }
    }

    /** Termine l'apprentissage ; [keep] = false rétablit la carte d'avant. */
    fun finishPadLearn(keep: Boolean) {
        val learn = _state.value.padLearn ?: return
        padLearnActive = false
        _state.update {
            val map = if (keep) it.padMap.copy(enabled = it.padMap.learnedCount > 0) else learn.previous
            it.copy(padMap = map, padLearn = null)
        }
        val map = _state.value.padMap
        Log.i("midi", if (keep) "Pads appris : ${map.notes.mapIndexed { i, n -> "${i + 1}=${if (n < 0) "-" else n}" }.joinToString(" ")}" else "Apprentissage des pads annulé")
        rebuildMidiRouting()
        saveSettings()
    }

    private var lastLearnMs = 0L

    private fun learnPadNote(note: Int, channel: Int, velocity: Int) {
        val st = _state.value
        val learn = st.padLearn ?: return
        val now = clock()
        // Rebond d'un pad (deux notes identiques très rapprochées) : ignoré.
        if (note == learn.lastNote && now - lastLearnMs < 300) return
        lastLearnMs = now
        val map = st.padMap.withNote(learn.pad, note)
        monitor.countNote(note, channel)
        monitor.add(now, MidiMonitor.describe(0x90 or channel, note, velocity) + " → pad ${learn.pad + 1} appris")
        Log.i("midi", "Pad ${learn.pad + 1} = note $note (canal ${channel + 1}, vélocité $velocity)")
        _padFlash.value = PadFlash(learn.pad, velocity / 127f, ++flashSerial)
        // On entend le son du pad : la correspondance se vérifie à l'oreille.
        val index = st.padPage * PadMap.PAD_COUNT + learn.pad
        if (map.actions[learn.pad] == PadAction.SOUND && index in st.song.instruments.indices) engine.trigger(index, velocity / 127f)
        if (learn.pad + 1 >= PadMap.PAD_COUNT) {
            _state.update { it.copy(padMap = map) }
            finishPadLearn(keep = true)
            message("Les 16 pads de la DR-101 sont associés aux pads de l'écran.")
        } else {
            _state.update { it.copy(padMap = map, padLearn = learn.copy(pad = learn.pad + 1, lastNote = note)) }
        }
    }

    fun setPadMapEnabled(enabled: Boolean) {
        _state.update { it.copy(padMap = it.padMap.copy(enabled = enabled && it.padMap.learnedCount > 0)) }
        Log.i("midi", if (_state.value.padMap.enabled) "Carte des pads apprise activée" else "Pads joués par la note MIDI des instruments")
        rebuildMidiRouting()
        saveSettings()
    }

    /** Le pad [pad] joue le pattern [pattern] (action « Jouer un pattern choisi »). */
    fun setPadPattern(pad: Int, pattern: Int) {
        if (pad !in 0 until PadMap.PAD_COUNT || pattern !in song.patterns.indices) return
        _state.update { it.copy(padMap = it.padMap.withPattern(pad, pattern)) }
        Log.i("midi", "Pad ${pad + 1} : joue le pattern « ${song.patterns[pattern].name} »")
        rebuildMidiRouting()
        saveSettings()
    }

    fun setPadAction(pad: Int, action: PadAction) {
        if (pad !in 0 until PadMap.PAD_COUNT) return
        _state.update { it.copy(padMap = it.padMap.withAction(pad, action)) }
        Log.i("midi", "Pad ${pad + 1} : ${action.label}")
        rebuildMidiRouting()
        saveSettings()
    }

    fun clearPadMap() {
        padLearnActive = false
        _state.update { it.copy(padMap = PadMap(), padLearn = null) }
        Log.i("midi", "Carte des pads effacée")
        rebuildMidiRouting()
        saveSettings()
    }

    // ===================================================================================== MIDI

    private var autoConnectSuppressed: Set<String> = emptySet()

    /**
     * Relit la liste des entrées MIDI (appelé au démarrage, au branchement ou
     * débranchement d'un appareil, et par le bouton « Actualiser ») ; connecte
     * automatiquement la DR-101 si besoin.
     */
    fun refreshMidiInputs() {
        val inputs = runCatching { platform.midiInputs() }.getOrElse {
            Log.w("midi", "Liste des entrées MIDI illisible", it)
            emptyList()
        }
        val previous = knownMidiIds
        val ids = inputs.map { it.id }.toSet()
        if (previous == null || ids != previous) {
            Log.i(
                "midi",
                "Entrées MIDI : " + if (inputs.isEmpty()) "aucune" else inputs.joinToString(" ; ") { d ->
                    "« ${d.name} »" + listOf(d.manufacturer, d.details).filter { it.isNotBlank() }.joinToString(", ").let { if (it.isEmpty()) "" else " ($it)" }
                },
            )
        }
        knownMidiIds = ids
        _state.update { it.copy(midiInputs = inputs) }

        val connected = connectedMidiId
        if (connected != null && connected !in ids) {
            val name = _state.value.midiConnected ?: connected
            logMidiSummary(name)
            platform.closeMidiInputs()
            connectedMidiId = null
            _state.update { it.copy(midiConnected = null) }
            Log.w("midi", "« $name » a été débranchée")
            message("« $name » débranchée.")
        }
        if (connectedMidiId == null && _state.value.midiAutoConnect) {
            val candidates = inputs.filter { it.id !in autoConnectSuppressed }
            val choice = candidates.firstOrNull { rememberedMidiName.isNotEmpty() && it.name == rememberedMidiName }
                ?: candidates.firstOrNull { d -> listOf("DR-101", "DR101", "Swissonic").any { d.name.contains(it, true) || d.manufacturer.contains(it, true) } }
                ?: candidates.firstOrNull { !it.isVirtual && (previous == null || it.id !in previous) }
            if (choice != null) {
                Log.i("midi", "Connexion automatique à « ${choice.name} »")
                connectMidi(choice.id, automatic = true)
            }
        }
    }

    fun connectMidi(id: String, automatic: Boolean = false) {
        platform.closeMidiInputs()
        val info = _state.value.midiInputs.firstOrNull { it.id == id }
        val name = info?.name ?: id
        val ok = runCatching { platform.openMidiInput(id) { s, d1, d2, ts -> onMidiMessage(s, d1, d2, ts) } }
            .onFailure { Log.e("midi", "Erreur à l'ouverture de « $name »", it) }
            .getOrDefault(false)
        connectedMidiId = if (ok) id else null
        firstNoteLogged = false
        monitor.reset()
        clockWasRunning = false
        _state.update { it.copy(midiConnected = if (ok) name else null) }
        if (ok) {
            Log.i("midi", "Entrée MIDI connectée : « $name »${info?.details?.takeIf { it.isNotBlank() }?.let { " — $it" } ?: ""}")
            message(if (automatic) "« $name » connectée : ses pads jouent les sons de l'appli." else "Entrée MIDI connectée : $name")
            rememberedMidiName = name
            autoConnectSuppressed = emptySet()
            saveSettings()
        } else {
            Log.w("midi", "Impossible d'ouvrir l'entrée MIDI « $name »")
            message("Impossible d'ouvrir l'entrée MIDI « $name ».")
        }
    }

    fun disconnectMidi() {
        val name = _state.value.midiConnected
        if (name != null) logMidiSummary(name)
        platform.closeMidiInputs()
        connectedMidiId = null
        // Pas de reconnexion automatique aux appareils présents : l'utilisateur l'a déconnecté.
        autoConnectSuppressed = _state.value.midiInputs.map { it.id }.toSet()
        rememberedMidiName = ""
        _state.update { it.copy(midiConnected = null) }
        Log.i("midi", "Entrée MIDI déconnectée${name?.let { " : « $it »" } ?: ""}")
        saveSettings()
    }

    private fun logMidiSummary(name: String) {
        val m = monitor.snapshot()
        Log.i(
            "midi",
            "Bilan « $name » : ${m.notes} note(s)" +
                (if (m.distinctNotes.isNotEmpty()) " (notes ${m.distinctNotes.joinToString()}, canal ${m.channels.joinToString()})" else "") +
                ", horloge ${m.clockPulses} impulsion(s)${m.clockBpm?.let { " ≈ ${MidiMonitor.formatBpm(it)} BPM" } ?: ""}" +
                ", start/stop ${m.startStop}, autres ${m.other}",
        )
    }

    fun setMidiSettings(settings: MidiSettings) {
        val before = _state.value.midiSettings
        _state.update { it.copy(midiSettings = settings) }
        engine.setMidiSettings(settings)
        rebuildMidiRouting()
        if (before.channel != settings.channel || before.clockSync != settings.clockSync || before.transportFollow != settings.transportFollow) {
            Log.i(
                "midi",
                "Réglages MIDI : canal ${if (settings.channel < 0) "tous" else settings.channel + 1}, horloge " +
                    "${if (settings.clockSync) "suivie" else "ignorée"}, start/stop ${if (settings.transportFollow) "suivis" else "ignorés"}",
            )
        }
        saveSettings()
    }

    /** Tampon de sortie (0 = automatique) : petit = pads plus réactifs, trop petit = craquements. */
    fun setAudioBufferFrames(frames: Int) {
        val ok = engine.setBufferFrames(frames.coerceAtLeast(0))
        _state.update { it.copy(audioBufferFrames = frames.coerceAtLeast(0), audioDescription = engine.description()) }
        drainEngineLog()
        refreshAudioInfo()
        Log.i("audio", "Tampon demandé : ${if (frames > 0) "$frames trames" else "automatique"}${if (ok) "" else " (refusé par la sortie audio)"}")
        if (!ok) message("La sortie audio a refusé ce tampon.")
        saveSettings()
    }

    /** PC : sortie audio choisie par son nom ("" = celle du système). */
    fun setAudioOutputDevice(name: String) {
        val ok = engine.setOutputDevice(name)
        _state.update { it.copy(audioDevice = name, audioDescription = engine.description(), audioOk = engine.isRunning || ok) }
        drainEngineLog()
        refreshAudioInfo()
        Log.i("audio", "Sortie choisie : ${name.ifEmpty { "celle du système" }}${if (ok) "" else " (ouverture impossible)"}")
        if (!ok) message("Impossible d'ouvrir la sortie « $name ».")
        saveSettings()
    }

    fun setInterpolation(mode: Interpolation) {
        engine.setInterpolation(mode)
        _state.update { it.copy(interpolation = mode) }
        Log.i("audio", "Interpolation : ${mode.label}")
        saveSettings()
    }

    fun refreshOutputDevices() {
        val list = runCatching { engine.outputDevices() }.getOrDefault(emptyList())
        _state.update { it.copy(outputDevices = list) }
    }

    fun setKeepScreenOn(on: Boolean) {
        _state.update { it.copy(keepScreenOn = on) }
        platform.keepScreenOn(on && _transport.value.playing)
        Log.i("app", "Écran allumé pendant la lecture : ${if (on) "oui" else "non"}")
        saveSettings()
    }

    fun setRecordQuantize(on: Boolean) {
        _state.update { it.copy(recordQuantize = on) }
        Log.i("app", "Prise en direct ${if (on) "calée sur la grille" else "au tick près (sans quantification)"}")
        saveSettings()
    }

    fun setCountInBars(bars: Int) {
        _state.update { it.copy(countInBars = bars.coerceIn(0, 2)) }
        Log.i("transport", "Décompte avant l'enregistrement : ${_state.value.countInBars} mesure(s)")
        saveSettings()
    }

    fun setMidiAutoConnect(on: Boolean) {
        _state.update { it.copy(midiAutoConnect = on) }
        Log.i("midi", "Connexion automatique ${if (on) "activée" else "désactivée"}")
        saveSettings()
        if (on) refreshMidiInputs()
    }

    fun clearMidiMonitor() {
        monitor.reset()
        publishMonitor()
    }

    private fun publishMonitor() {
        val snap = monitor.snapshot()
        if (snap != _midiMonitor.value) _midiMonitor.value = snap
        if (snap.clockRunning != clockWasRunning) {
            clockWasRunning = snap.clockRunning
            val source = _state.value.midiConnected ?: "?"
            if (snap.clockRunning) Log.i("midi", "Horloge MIDI reçue de « $source »")
            else Log.i("midi", "Horloge MIDI arrêtée (${snap.clockPulses} impulsions${snap.clockBpm?.let { ", ≈ ${MidiMonitor.formatBpm(it)} BPM" } ?: ""})")
        }
    }

    // ================================================================================== kits

    fun refreshKits() {
        scope.launch {
            val list = withContext(io) { kits.list() }
            _state.update { it.copy(kits = list) }
        }
    }

    /** Remplace le kit de la chanson (les notes sont conservées, comme dans Hydrogen). */
    fun loadKit(kit: KitInfo) {
        scope.launch {
            Log.i("kit", "Chargement du kit « ${kit.name} » (${kit.directory})")
            val drumkit = withContext(io) { runCatching { kits.load(kit.directory) } }.getOrElse {
                Log.w("kit", "Kit « ${kit.name} » illisible", it)
                message("Kit illisible : ${it.message}")
                return@launch
            }
            edit(syncEngine = false) { SongEdits.replaceKit(it, drumkit) }
            reloadInstruments()
            syncSong()
            message("Kit « ${drumkit.name} » chargé (${drumkit.instruments.size} instruments).")
        }
    }

    fun importKit(source: ImportSource) {
        scope.launch {
            Log.i("kit", "Import du kit « ${source.displayName} »")
            _state.update { it.copy(busy = "Import du kit « ${source.displayName} »…", busyKind = BusyKind.LOADING) }
            val result = withContext(io) { runCatching { kits.install(source) } }
            _state.update { it.copy(busy = null, busyKind = null) }
            result.onSuccess { info ->
                val list = withContext(io) { kits.list() }
                _state.update { it.copy(kits = list) }
                Log.i("kit", "Kit « ${info.name} » installé : ${info.instrumentCount} instruments, ${info.directory}")
                message("Kit « ${info.name} » installé (${info.instrumentCount} instruments).")
            }.onFailure {
                Log.w("kit", "Import de « ${source.displayName} » impossible", it)
                message("Import impossible : ${it.message}")
            }
        }
    }

    fun deleteKit(kit: KitInfo) {
        scope.launch {
            val ok = withContext(io) { kits.delete(kit) }
            Log.i("kit", "Suppression du kit « ${kit.name} » : ${if (ok) "faite" else "refusée"}")
            refreshKits()
            message(if (ok) "Kit « ${kit.name} » supprimé." else "Ce kit ne peut pas être supprimé.")
        }
    }

    fun exportKit(kit: KitInfo) {
        platform.saveDocument(DocumentKind.KIT, "${safeFileName(kit.name)}.h2drumkit", produce = { path ->
            withContext(io) { runCatching { kits.exportH2Drumkit(kit, path) }.isSuccess }
        }) { dest -> if (dest != null) message("Kit exporté : $dest") }
    }

    // ============================================================================ fichiers

    fun newSong() {
        scope.launch {
            val kitName = song.instruments.firstOrNull()?.drumkitName ?: DEFAULT_KIT
            val info = kits.findByName(kitName) ?: _state.value.kits.firstOrNull()
            val kit = info?.let { k -> withContext(io) { runCatching { kits.load(k.directory) }.getOrNull() } }
            setSong(SongEdits.newSong(kit), path = null, modified = false)
        }
    }

    fun openSong(source: ImportSource) {
        scope.launch {
            val parsed = withContext(io) { runCatching { H2SongFormat.parse(source.readBytes().decodeToString()) } }
            parsed.onFailure { Log.w("fichier", "Chanson « ${source.displayName} » illisible", it) }
            parsed.onSuccess { s ->
                Log.i("fichier", "Chanson importée : « ${source.displayName} »")
                val local = withContext(io) {
                    // Copie locale dans les chansons de l'application.
                    val path = storage.join(storage.songsDir, safeFileName(source.displayName.ifBlank { s.name }).let {
                        if (it.endsWith(".h2song")) it else "$it.h2song"
                    })
                    runCatching { storage.writeText(path, H2SongFormat.write(s)) }
                    path
                }
                setSong(s, local, modified = false)
                message("Chanson « ${s.name} » ouverte (${s.patterns.size} patterns).")
            }.onFailure { message("Chanson illisible : ${it.message}") }
        }
    }

    fun openSongFile(path: String) {
        scope.launch {
            Log.i("fichier", "Ouverture de $path")
            val parsed = withContext(io) { runCatching { H2SongFormat.parse(storage.readText(path)) } }
            parsed.onSuccess { setSong(it, path, modified = false) }
                .onFailure {
                    Log.w("fichier", "Chanson illisible : $path", it)
                    message("Chanson illisible : ${it.message}")
                }
        }
    }

    fun listSongs(): List<String> = storage.list(storage.songsDir, setOf("h2song"))

    private fun songXml(s: Song): String = H2SongFormat.write(s) { inst, layer -> layerFileName(inst, layer) }

    /** Écrit les échantillons des kits par leur nom relatif, comme Hydrogen. */
    private fun layerFileName(inst: Instrument, layer: org.hydrogenoid.core.model.Layer): String {
        val f = layer.filename.replace('\\', '/')
        val dir = inst.drumkitPath.replace('\\', '/').trimEnd('/')
        return if (dir.isNotEmpty() && f.startsWith("$dir/")) f.removePrefix("$dir/") else layer.filename
    }

    /**
     * Enregistre dans le fichier courant (ou dans les chansons de l'application) ;
     * [onSaved] est appelé ensuite, seulement si l'enregistrement a réussi.
     */
    fun saveSong(onSaved: (() -> Unit)? = null) {
        val st = _state.value
        val path = st.songPath ?: storage.join(storage.songsDir, safeFileName(st.song.name) + ".h2song")
        val generation = songGeneration
        scope.launch {
            val ok = withContext(io) { runCatching { storage.writeText(path, songXml(st.song)) } }
            ok.onSuccess {
                // Autre chanson chargée pendant l'écriture : son chemin et son état ne sont pas touchés.
                if (generation == songGeneration) {
                    _state.update { it.copy(songPath = path, modified = it.song !== st.song) }
                }
                Log.i("fichier", "Chanson enregistrée : $path")
                message("Chanson enregistrée : ${storage.fileName(path)}")
                saveSettings()
                onSaved?.invoke()
            }.onFailure {
                Log.e("fichier", "Échec de l'enregistrement de $path", it)
                message("Échec de l'enregistrement : ${it.message}")
            }
        }
    }

    /** Exporte le .h2song vers un emplacement choisi (pour Hydrogen sur PC, partage…). */
    fun exportSong() {
        val s = song
        platform.saveDocument(DocumentKind.SONG, safeFileName(s.name) + ".h2song", produce = { path ->
            withContext(io) { runCatching { storage.writeText(path, songXml(s)) }.isSuccess }
        }) { dest -> if (dest != null) message("Chanson exportée : $dest") }
    }

    fun importMidi(source: ImportSource) {
        scope.launch {
            val result = withContext(io) { runCatching { MidiSongConverter.import(source.readBytes(), song, "MIDI") } }
            result.onFailure { Log.w("fichier", "Fichier MIDI « ${source.displayName} » illisible", it) }
            result.onSuccess { r ->
                Log.i("fichier", "MIDI importé de « ${source.displayName} » : ${r.importedNotes} notes, ${r.song.patterns.size} patterns, notes sans instrument : ${r.unmappedNotes.sorted()}")
                edit { r.song.copy(name = if (song.patterns.all { it.notes.isEmpty() }) source.displayName.substringBeforeLast('.') else song.name) }
                _state.update { it.copy(selectedPattern = 0) }
                syncPlayback()
                val extra = if (r.unmappedNotes.isNotEmpty()) " — ${r.skippedNotes} note(s) sans instrument (notes MIDI ${r.unmappedNotes.sorted().joinToString()})" else ""
                message("MIDI importé : ${r.importedNotes} notes, ${r.song.patterns.size} patterns, ${r.song.sequence.size} mesures$extra")
            }.onFailure { message("Fichier MIDI illisible : ${it.message}") }
        }
    }

    fun exportMidi(multiTrack: Boolean = true) {
        val s = song
        val mode = s.mode
        val selection = playingSelection()
        val loops = _state.value.exportSettings.loops
        platform.saveDocument(DocumentKind.MIDI, safeFileName(s.name) + ".mid", produce = { path ->
            withContext(io) {
                runCatching { storage.writeBytes(path, MidiSongConverter.export(s, multiTrack, mode, selection, loops)) }.isSuccess
            }
        }) { dest -> if (dest != null) message("MIDI exporté : $dest") }
    }

    fun importPattern(source: ImportSource) {
        scope.launch {
            val result = withContext(io) { runCatching { H2PatternFormat.parse(source.readBytes().decodeToString()) } }
            result.onFailure { Log.w("fichier", "Pattern « ${source.displayName} » illisible", it) }
            result.onSuccess { file ->
                Log.i("fichier", "Pattern importé : « ${file.pattern.name} » (${file.pattern.notes.size} notes)")
                var newIndex = 0
                edit { s ->
                    val name = SongEdits.uniquePatternName(s, file.pattern.name)
                    val validIds = s.instruments.map { it.id }.toSet()
                    val p = file.pattern.copy(name = name, notes = file.pattern.notes.filter { it.instrumentId in validIds })
                    newIndex = s.patterns.size
                    s.copy(patterns = s.patterns + p)
                }
                selectPattern(newIndex)
                val currentKit = song.instruments.firstOrNull()?.drumkitName.orEmpty()
                val kitHint = if (file.drumkitName.isNotBlank() && !KitNames.same(file.drumkitName, currentKit)) {
                    " Prévu pour le kit « ${file.drumkitName} » : notes placées par numéro d'instrument, comme dans Hydrogen."
                } else ""
                if (kitHint.isNotEmpty()) Log.i("fichier", "Pattern prévu pour « ${file.drumkitName} », kit actuel « $currentKit »")
                message("Pattern « ${file.pattern.name} » importé.$kitHint")
            }.onFailure { message("Pattern illisible : ${it.message}") }
        }
    }

    fun exportPattern() {
        val p = _state.value.pattern ?: return
        val s = song
        val file = PatternFile(s.instruments.firstOrNull()?.drumkitName ?: "", s.author, s.license, p)
        platform.saveDocument(DocumentKind.PATTERN, safeFileName(p.name) + ".h2pattern", produce = { path ->
            withContext(io) { runCatching { storage.writeText(path, H2PatternFormat.write(file)) }.isSuccess }
        }) { dest -> if (dest != null) message("Pattern exporté : $dest") }
    }

    fun setExportSettings(settings: ExportSettings) {
        _state.update { it.copy(exportSettings = settings) }
        saveSettings()
    }

    /**
     * Rendu audio de la chanson (mode chanson) ou du pattern (mode pattern) en WAV
     * stéréo, prêt à copier sur l'enregistreur multipiste. [stems] : une piste par
     * instrument en plus (dans un dossier à côté du fichier, ou dossier temporaire).
     */
    fun exportAudio(settings: ExportSettings = _state.value.exportSettings, stems: Boolean = false) {
        val s = song
        val mode = s.mode
        if (mode == PlaybackMode.SONG && s.sequence.isEmpty()) {
            message("La séquence est vide : rien à exporter en mode chanson.")
            return
        }
        val base = safeFileName(s.name)
        // Nom court (8 caractères) : l'import de piste du DP-008EX n'accepte que ceux-là.
        val shortName = RecorderNames.shortName(s.name)
        platform.saveDocument(DocumentKind.WAV, "$shortName.wav", produce = { path ->
            val stemsDir = if (stems) {
                storage.join(path.substringBeforeLast('/', storage.exportsDir), "${base}_pistes").also { storage.mkdirs(it) }
            } else ""
            Log.i(
                "export",
                "Export WAV : ${settings.sampleRate} Hz, ${settings.format.bits} bits, ${if (mode == PlaybackMode.SONG) "chanson (${s.sequence.size} colonnes)" else "pattern"}, " +
                    "${settings.loops} passage(s), traîne ${settings.tailSeconds} s${if (settings.includeMetronome) ", métronome" else ""}${if (stems) ", pistes séparées dans $stemsDir" else ""}",
            )
            _state.update { it.copy(busy = "Export audio…", progress = 0f, busyKind = BusyKind.EXPORT) }
            val progressJob = scope.launch {
                while (isActive) {
                    _state.update { it.copy(progress = engine.renderProgress()) }
                    delay(100)
                }
            }
            val rc = withContext(io) {
                engine.render(
                    RenderRequest(
                        path = path, sampleRate = settings.sampleRate, format = settings.format, mode = mode,
                        loops = settings.loops, tailSeconds = settings.tailSeconds,
                        includeMetronome = settings.includeMetronome, stemsDirectory = stemsDir,
                    ),
                )
            }
            progressJob.cancel()
            _state.update { it.copy(busy = null, progress = null, busyKind = null) }
            drainEngineLog()
            if (rc != 0 && rc != -2) {
                Log.e("export", "Échec de l'export audio (code $rc)")
                message("Échec de l'export audio (code $rc).")
            }
            if (stems && rc == 0) message("Pistes séparées écrites dans : $stemsDir")
            rc == 0
        }) { dest -> if (dest != null) message("Export audio terminé : $dest") }
    }

    /** Annule l'opération longue en cours (export audio ou téléchargement d'un kit). */
    fun cancelBusy() {
        when (_state.value.busyKind) {
            BusyKind.EXPORT -> engine.cancelRender()
            BusyKind.DOWNLOAD -> onlineKitService?.cancel()
            else -> {}
        }
    }

    fun cancelExport() = cancelBusy()

    // ===================================================== kits en ligne (hydrogen-music.org)

    val onlineKitsAvailable: Boolean get() = onlineKitService != null

    /** Affiche la liste en cache puis, si [refresh], la télécharge à nouveau. */
    fun loadOnlineKits(refresh: Boolean = true) {
        val service = onlineKitService ?: return
        scope.launch {
            if (_state.value.onlineKits == null) {
                val cached = withContext(io) { runCatching { service.cachedIndex() }.getOrNull() }
                if (cached != null) _state.update { it.copy(onlineKits = cached) }
            }
            if (!refresh || _state.value.onlineKitsLoading) return@launch
            _state.update { it.copy(onlineKitsLoading = true, onlineKitsError = null) }
            val result = withContext(io) { runCatching { service.fetchIndex() } }
            result.onSuccess { index -> _state.update { it.copy(onlineKits = index, onlineKitsLoading = false) } }
                .onFailure { e ->
                    _state.update { it.copy(onlineKitsLoading = false, onlineKitsError = e.message ?: e.toString()) }
                }
        }
    }

    val onlineLibraryAvailable: Boolean get() = onlineLibraryService != null

    /** Liste des patterns et chansons partagés : celle en cache tout de suite, puis la liste à jour. */
    fun loadOnlineLibrary(refresh: Boolean = true) {
        val service = onlineLibraryService ?: return
        scope.launch {
            if (_state.value.onlineLibrary == null) {
                val cached = withContext(io) { runCatching { service.cachedLibrary() }.getOrNull() }
                if (cached != null) _state.update { it.copy(onlineLibrary = cached) }
            }
            if (!refresh || _state.value.onlineLibraryLoading) return@launch
            _state.update { it.copy(onlineLibraryLoading = true, onlineLibraryError = null) }
            val result = withContext(io) { runCatching { service.fetchLibrary() } }
            result.onSuccess { lib -> _state.update { it.copy(onlineLibrary = lib, onlineLibraryLoading = false) } }
                .onFailure { e ->
                    _state.update { it.copy(onlineLibraryLoading = false, onlineLibraryError = e.message ?: e.toString()) }
                }
        }
    }

    /** Ajoute un pattern partagé à la chanson (notes associées par numéro d'instrument, comme dans Hydrogen). */
    fun importOnlinePattern(item: OnlineLibraryItem) = downloadOnlineItem(item) { bytes ->
        importPattern(BytesSource(item.fileName, bytes))
    }

    /** Ouvre une chanson partagée (copie gardée dans les chansons de l'appli). */
    fun openOnlineSong(item: OnlineLibraryItem) = downloadOnlineItem(item) { bytes ->
        openSong(BytesSource(item.fileName, bytes))
    }

    private fun downloadOnlineItem(item: OnlineLibraryItem, then: (ByteArray) -> Unit) {
        val service = onlineLibraryService ?: return
        if (_state.value.onlineLibraryDownloading != null) return
        _state.update { it.copy(onlineLibraryDownloading = item.url) }
        scope.launch {
            val result = withContext(io) { runCatching { service.downloadItem(item) } }
            _state.update { it.copy(onlineLibraryDownloading = null) }
            result.onSuccess(then).onFailure { e ->
                Log.w("patterns-en-ligne", "Échec du téléchargement de « ${item.name} » (${item.url})", e)
                message("Téléchargement de « ${item.name} » impossible : ${e.message}")
            }
        }
    }

    private class BytesSource(override val displayName: String, private val bytes: ByteArray) : ImportSource {
        override fun readBytes(): ByteArray = bytes
    }

    /** Télécharge, vérifie et installe un kit publié sur hydrogen-music.org ; [loadAfter] le charge ensuite. */
    fun installOnlineKit(kit: OnlineKit, loadAfter: Boolean = false) {
        val service = onlineKitService ?: return
        if (_state.value.busy != null) return
        scope.launch {
            _state.update { it.copy(busy = "Téléchargement de « ${kit.name} »…", progress = 0f, busyKind = BusyKind.DOWNLOAD) }
            val downloaded = withContext(io) {
                runCatching {
                    service.download(kit) { done, total ->
                        if (total > 0) _state.update { it.copy(progress = (done.toFloat() / total).coerceIn(0f, 1f) * 0.92f) }
                    }
                }
            }
            val source = downloaded.getOrElse { e ->
                _state.update { it.copy(busy = null, progress = null, busyKind = null) }
                Log.w("kits-en-ligne", "Échec du téléchargement de « ${kit.name} » (${kit.url})", e)
                message("Téléchargement de « ${kit.name} » impossible : ${e.message}")
                return@launch
            }
            _state.update { it.copy(busy = "Installation de « ${kit.name} »…", progress = 0.96f, busyKind = BusyKind.LOADING) }
            val installed = withContext(io) {
                val r = runCatching { kits.install(source) }
                runCatching { service.cleanup(source) }
                r
            }
            _state.update { it.copy(busy = null, progress = null, busyKind = null) }
            installed.onSuccess { info ->
                val list = withContext(io) { kits.list() }
                _state.update { it.copy(kits = list) }
                Log.i("kits-en-ligne", "Kit « ${info.name} » installé : ${info.instrumentCount} instruments, ${info.directory}")
                message("Kit « ${info.name} » installé (${info.instrumentCount} instruments).")
                if (loadAfter) loadKit(info)
            }.onFailure { e ->
                Log.w("kits-en-ligne", "Installation de « ${kit.name} » impossible", e)
                message("Installation de « ${kit.name} » impossible : ${e.message}")
            }
        }
    }

    /** Kit installé correspondant à un kit en ligne (même nom ou même dossier), ou null. */
    fun installedKitFor(kit: OnlineKit): KitInfo? = _state.value.kits.firstOrNull { k ->
        k.name.equals(kit.name, ignoreCase = true) ||
            (kit.folderName.isNotBlank() && k.directory.replace('\\', '/').substringAfterLast('/').equals(kit.folderName, ignoreCase = true))
    }

    // ================================================================ journal de session

    fun setLogVerbose(on: Boolean) {
        logStore?.verbose = on
        _state.update { it.copy(logVerbose = on) }
        Log.i("app", if (on) "Journal détaillé activé (MIDI, débogage)" else "Journal détaillé désactivé")
        saveSettings()
    }

    /** Enregistre les dernières sessions du journal dans un fichier texte choisi par l'utilisateur. */
    fun exportLogs() {
        val store = logStore ?: return
        val stamp = store.currentFile?.substringAfterLast('/')?.substringAfterLast('\\')?.removePrefix("session-")?.removeSuffix(".log") ?: "session"
        platform.saveDocument(DocumentKind.LOG, "hydrogenoid-journal-$stamp.txt", produce = { path ->
            withContext(io) { runCatching { store.exportTo(path, 10) }.onFailure { Log.w("app", "Export du journal impossible", it) }.isSuccess }
        }) { dest -> if (dest != null) message("Journal exporté : $dest") }
    }

    // ======================================================== sélecteurs de fichiers

    fun promptOpenSong() = platform.openDocument(DocumentKind.SONG) { it?.let(::openSong) }

    fun promptImportMidi() = platform.openDocument(DocumentKind.MIDI) { it?.let(::importMidi) }

    fun promptImportPattern() = platform.openDocument(DocumentKind.PATTERN) { it?.let(::importPattern) }

    fun promptImportKit() = platform.openDocument(DocumentKind.KIT) { it?.let(::importKit) }

    fun promptImportKitFolder() = platform.openKitFolder { it?.let(::importKit) }

    fun deleteSongFile(path: String) {
        scope.launch {
            withContext(io) { storage.delete(path) }
            if (_state.value.songPath == path) _state.update { it.copy(songPath = null, modified = true) }
        }
    }

    // ============================================================== réglages et session

    private fun applySettings(s: Map<String, String>) {
        val midi = MidiSettings(
            channel = s["midi.channel"]?.toIntOrNull() ?: -1,
            clockSync = s["midi.clockSync"] == "true",
            transportFollow = s["midi.transportFollow"] == "true",
            syncOffsetMs = s["midi.offsetMs"]?.toFloatOrNull() ?: 0f,
        )
        // Réglages d'export de la 0.3 (48 kHz / 24 bits par défaut) remplacés par 44,1 kHz / 16 bits.
        val exportV2 = s["export.v"] == "2"
        val export = ExportSettings(
            sampleRate = (if (exportV2) s["export.sampleRate"]?.toIntOrNull() else null)?.takeIf { it in ExportSettings.SAMPLE_RATES } ?: 44100,
            format = ExportFormat.PCM16,
            tailSeconds = s["export.tail"]?.toFloatOrNull() ?: 3f,
            loops = s["export.loops"]?.toIntOrNull() ?: 1,
            includeMetronome = s["export.metronome"] == "true",
        )
        val resolution = runCatching { GridResolution.valueOf(s["ui.resolution"] ?: "") }.getOrDefault(GridResolution.SIXTEENTH)
        val padMap = PadMap.parse(s["pads.notes"], s["pads.actions"], s["pads.enabled"], s["pads.patterns"])
        rememberedMidiName = s["midi.deviceName"].orEmpty()
        val verbose = s["log.verbose"] == "true"
        logStore?.verbose = verbose
        _state.update {
            it.copy(
                midiSettings = midi, exportSettings = export, resolution = resolution, metronomeOn = s["metronome.on"] == "true",
                midiAutoConnect = s["midi.auto"] != "false", padMap = padMap, padPage = s["pads.page"]?.toIntOrNull()?.coerceAtLeast(0) ?: 0,
                logVerbose = verbose,
                countInBars = s["record.countIn"]?.toIntOrNull()?.coerceIn(0, 2) ?: 1,
                keepScreenOn = s["play.keepScreenOn"] != "false",
                recordQuantize = s["record.quantize"] != "false",
                audioBufferFrames = s["audio.bufferFrames"]?.toIntOrNull()?.coerceAtLeast(0) ?: 0,
                audioDevice = s["audio.device"].orEmpty(),
                interpolation = Interpolation.entries.firstOrNull { it.name == s["audio.interpolation"] } ?: Interpolation.LINEAR,
            )
        }
        engine.setMidiSettings(midi)
    }

    private fun saveSettings(extra: Map<String, String> = emptyMap()) {
        val st = _state.value
        val values = runCatching { storage.loadSettings() }.getOrDefault(emptyMap()).toMutableMap()
        values["midi.channel"] = st.midiSettings.channel.toString()
        values["midi.clockSync"] = st.midiSettings.clockSync.toString()
        values["midi.transportFollow"] = st.midiSettings.transportFollow.toString()
        values["midi.offsetMs"] = st.midiSettings.syncOffsetMs.toString()
        values["export.v"] = "2"
        values["export.sampleRate"] = st.exportSettings.sampleRate.toString()
        values["export.format"] = st.exportSettings.format.name
        values["export.tail"] = st.exportSettings.tailSeconds.toString()
        values["export.loops"] = st.exportSettings.loops.toString()
        values["export.metronome"] = st.exportSettings.includeMetronome.toString()
        values["ui.resolution"] = st.resolution.name
        values["metronome.on"] = st.metronomeOn.toString()
        values["session.songPath"] = st.songPath ?: ""
        values["midi.auto"] = st.midiAutoConnect.toString()
        values["midi.deviceName"] = rememberedMidiName
        values.remove("midi.device")
        values["pads.notes"] = st.padMap.serializeNotes()
        values["pads.actions"] = st.padMap.serializeActions()
        values["pads.enabled"] = st.padMap.enabled.toString()
        values["pads.patterns"] = st.padMap.serializePatterns()
        values["pads.page"] = st.padPage.toString()
        values["log.verbose"] = st.logVerbose.toString()
        values["record.countIn"] = st.countInBars.toString()
        values["play.keepScreenOn"] = st.keepScreenOn.toString()
        values["record.quantize"] = st.recordQuantize.toString()
        values["audio.bufferFrames"] = st.audioBufferFrames.toString()
        values["audio.device"] = st.audioDevice
        values["audio.interpolation"] = st.interpolation.name
        values.putAll(extra)
        // Écritures dans l'ordre des changements : la dernière valeur gagne toujours.
        scope.launch(settingsIo) { runCatching { storage.saveSettings(values) } }
    }

    private fun scheduleAutosave() {
        autosaveJob?.cancel()
        autosaveJob = scope.launch {
            delay(2500)
            autosaveNow()
        }
    }

    /** Écrit tout de suite la sauvegarde automatique (mise en arrière-plan sur Android). */
    fun flushAutosave() {
        autosaveJob?.cancel()
        scope.launch(io) { autosaveNow() }
    }

    private fun autosaveNow() {
        val st = _state.value
        val xml = runCatching { songXml(st.song) }.getOrNull() ?: return
        runCatching { storage.writeText(autosavePath, xml) }
        saveSettings(extra = mapOf("session.modified" to st.modified.toString()))
    }

    /** Session précédente : sauvegarde automatique si elle avait des changements, sinon le fichier. */
    private fun restoreSession(settings: Map<String, String>): Triple<Song, String?, Boolean>? {
        val path = settings["session.songPath"]?.takeIf { it.isNotBlank() }
        val modified = settings["session.modified"] == "true"
        if (storage.exists(autosavePath) && (modified || path == null)) {
            runCatching { H2SongFormat.parse(storage.readText(autosavePath)) }.getOrNull()?.let {
                return Triple(it, path, modified)
            }
        }
        if (path != null && storage.exists(path)) {
            runCatching { H2SongFormat.parse(storage.readText(path)) }.getOrNull()?.let { return Triple(it, path, false) }
        }
        return null
    }

    companion object {
        const val DEFAULT_KIT = "GMRockKit"
        private const val MAX_UNDO = 200

        fun safeFileName(name: String): String =
            name.trim().replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001F]"), "_").ifEmpty { "sans_titre" }
    }
}
