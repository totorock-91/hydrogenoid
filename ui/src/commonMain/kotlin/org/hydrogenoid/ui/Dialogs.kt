package org.hydrogenoid.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.hydrogenoid.core.HydrogenoidVersion
import org.hydrogenoid.core.app.AppController
import org.hydrogenoid.core.app.AppState
import org.hydrogenoid.core.app.ExportSettings
import org.hydrogenoid.core.app.MidiMonitor
import org.hydrogenoid.core.app.MidiMonitorState
import org.hydrogenoid.core.app.RecorderNames
import org.hydrogenoid.core.format.NoteKey
import org.hydrogenoid.core.model.PlaybackMode
import kotlin.math.roundToInt

@Composable
fun TextInputDialog(title: String, initial: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { OutlinedTextField(value = text, onValueChange = { text = it }, singleLine = true, modifier = Modifier.keepSpacebar()) },
        confirmButton = { TextButton(onClick = { onConfirm(text) }) { Text("OK") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annuler") } },
    )
}

/** Propriétés d'une note (appui long dans la grille). */
@Composable
fun NoteDialog(controller: AppController, state: AppState, instrumentId: Int, position: Int, onDismiss: () -> Unit) {
    val note = state.pattern?.notes?.firstOrNull { it.instrumentId == instrumentId && it.position == position }
    LaunchedEffect(note == null) { if (note == null) onDismiss() }
    if (note == null) return
    val inst = state.song.instruments.firstOrNull { it.id == instrumentId }
    fun update(transform: (org.hydrogenoid.core.model.Note) -> org.hydrogenoid.core.model.Note) {
        controller.updateNote(note, transform(note), key = "dialog")
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Note — ${inst?.name ?: "?"} (temps ${position / 48 + 1}, tick ${position % 48})") },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Fermer") } },
        dismissButton = {
            TextButton(onClick = {
                controller.deleteNote(note)
                onDismiss()
            }) { Text("Supprimer", color = H2Colors.red) }
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                LabeledSlider("Vélocité", note.velocity, { v -> update { it.copy(velocity = v) } }, 0f..1f, { "${(it * 127).roundToInt()}" })
                LabeledSlider("Panoramique", note.pan, { v -> update { it.copy(pan = v) } }, -1f..1f, ::formatPan)
                LabeledSlider("Avance / retard", note.leadLag, { v -> update { it.copy(leadLag = v) } }, -1f..1f, { "${(it * 5 * 10).roundToInt() / 10f} ticks" })
                LabeledSlider("Probabilité", note.probability, { v -> update { it.copy(probability = v) } }, 0f..1f, ::formatPercent)
                LabeledSlider(
                    "Longueur", if (note.length < 0) 0f else note.length.toFloat(),
                    { v -> update { it.copy(length = if (v < 1f) -1 else v.roundToInt()) } },
                    0f..192f, { if (it < 1f) "échantillon entier" else "${it.roundToInt()} ticks" },
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Hauteur", Modifier.weight(1f))
                    Stepper(
                        NoteKey.format(note.key, note.octave),
                        { update { n -> val total = (n.octave * 12 + n.key - 1).coerceAtLeast(-36); n.copy(key = Math.floorMod(total, 12), octave = Math.floorDiv(total, 12)) } },
                        { update { n -> val total = (n.octave * 12 + n.key + 1).coerceAtMost(47); n.copy(key = Math.floorMod(total, 12), octave = Math.floorDiv(total, 12)) } },
                        width = 64.dp,
                    )
                }
                LabeledSwitch("Note-off (coupe l'instrument)", note.noteOff, { v -> update { it.copy(noteOff = v) } })
            }
        },
    )
}

private object Math {
    fun floorMod(a: Int, b: Int): Int = ((a % b) + b) % b
    fun floorDiv(a: Int, b: Int): Int = (a - floorMod(a, b)) / b
}

@Composable
fun ColumnMenuDialog(
    column: Int,
    hasMarker: Boolean,
    onDismiss: () -> Unit,
    onLocate: () -> Unit,
    onInsertBefore: () -> Unit,
    onInsertAfter: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
    onTempo: () -> Unit,
    onRemoveTempo: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Colonne ${column + 1}") },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Fermer") } },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                @Composable
                fun row(label: String, action: () -> Unit) = ClickableRow(label) {
                    action()
                    onDismiss()
                }
                row("Lire à partir d'ici", onLocate)
                row("Insérer une colonne avant", onInsertBefore)
                row("Insérer une colonne après", onInsertAfter)
                row("Dupliquer la colonne", onDuplicate)
                row("Supprimer la colonne", onDelete)
                row(if (hasMarker) "Modifier le changement de tempo" else "Changement de tempo ici…", onTempo)
                if (hasMarker) row("Retirer le changement de tempo", onRemoveTempo)
            }
        },
    )
}

@Composable
fun OpenSongDialog(controller: AppController, onDismiss: () -> Unit) {
    var songs by remember { mutableStateOf(controller.listSongs()) }
    var confirmDelete by remember { mutableStateOf<String?>(null) }
    val guard = LocalReplaceGuard.current
    fun nameOf(path: String) = path.substringAfterLast('/').substringAfterLast('\\').removeSuffix(".h2song")
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Ouvrir une chanson") },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Fermer") } },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                ClickableRow("Importer un fichier .h2song…", "Depuis le téléphone, une carte SD, Hydrogen sur PC…") {
                    guard(controller::promptOpenSong)
                    onDismiss()
                }
                ClickableRow("Importer un fichier MIDI…", "Chaque mesure devient un pattern") {
                    controller.promptImportMidi()
                    onDismiss()
                }
                HorizontalDivider()
                Text("Chansons de l'application", fontSize = 12.sp, color = H2Colors.textDim)
                if (songs.isEmpty()) Text("Aucune chanson enregistrée pour l'instant.", fontSize = 13.sp)
                for (path in songs) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            ClickableRow(nameOf(path)) {
                                guard { controller.openSongFile(path) }
                                onDismiss()
                            }
                        }
                        IconButton2(H2Icons.Delete, "Supprimer", { confirmDelete = path }, size = 34.dp)
                    }
                }
            }
        },
    )
    confirmDelete?.let { path ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Supprimer « ${nameOf(path)} » ?") },
            text = { Text("La chanson sera effacée définitivement.") },
            confirmButton = {
                TextButton(onClick = {
                    controller.deleteSongFile(path)
                    songs = songs - path
                    confirmDelete = null
                }) { Text("Supprimer", color = H2Colors.red) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Annuler") } },
        )
    }
}

@Composable
fun ExportAudioDialog(controller: AppController, state: AppState, onDismiss: () -> Unit) {
    var settings by remember { mutableStateOf(state.exportSettings) }
    var stems by remember { mutableStateOf(false) }
    val mode = state.song.mode
    val shortName = RecorderNames.shortName(state.song.name)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Exporter l'audio (WAV stéréo)") },
        confirmButton = {
            TextButton(onClick = {
                controller.setExportSettings(settings)
                controller.exportAudio(settings, stems)
                onDismiss()
            }) { Text("Exporter") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annuler") } },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (mode == PlaybackMode.SONG) "Mode chanson : toute la séquence (${formatBars(state.song.sequence.size)})."
                    else "Mode pattern : le(s) pattern(s) sélectionné(s), répété(s).",
                    fontSize = 13.sp,
                )
                if (state.song.masterMono) {
                    Text("« Mono » est activé dans le mixeur : le même son à gauche et à droite.", fontSize = 12.sp, color = H2Colors.highlight)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Fréquence", Modifier.weight(1f))
                    Dropdown(
                        settings.sampleRate, ExportSettings.SAMPLE_RATES,
                        { if (it == 44100) "44,1 kHz" else "${it / 1000} kHz" },
                        { settings = settings.copy(sampleRate = it) },
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Format", Modifier.weight(1f))
                    Text("16 bits (PCM)", fontSize = 14.sp, color = H2Colors.textDim)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(if (mode == PlaybackMode.SONG) "Répétitions" else "Boucles", Modifier.weight(1f))
                    Stepper(settings.loops.toString(), { settings = settings.copy(loops = (settings.loops - 1).coerceAtLeast(1)) }, { settings = settings.copy(loops = (settings.loops + 1).coerceAtMost(64)) })
                }
                LabeledSlider("Traîne après la fin", settings.tailSeconds, { settings = settings.copy(tailSeconds = (it * 2).roundToInt() / 2f) }, 0f..10f, { if (it == 0f) "aucune (coupe nette)" else "$it s" })
                LabeledSwitch("Inclure le métronome", settings.includeMetronome, { settings = settings.copy(includeMetronome = it) })
                // Sur le téléphone, le fichier passe par un dossier privé : les pistes y resteraient invisibles.
                if (!controller.platform.isMobile) LabeledSwitch("Aussi une piste par instrument", stems, { stems = it })
                Text("Nom proposé : $shortName.wav (8 caractères au plus, lisible par le DP-008EX).", fontSize = 12.sp)
                if (settings.sampleRate != 44100) {
                    Text("À 48 kHz, le DP-008EX ne verra pas ce fichier à l'import : il n'importe que du 44,1 kHz.", fontSize = 12.sp, color = H2Colors.red)
                }
                Text(
                    "TASCAM DP-008EX : pour importer le WAV sur deux pistes, branchez l'enregistreur en USB (mode MULTI TRACK), " +
                        "copiez le fichier dans le dossier WAVE de la carte SD, puis utilisez l'import de piste (IMPORT TRACK) " +
                        "vers deux pistes vides. Si vous enregistrez par les entrées A et B, ces réglages n'ont pas d'importance.",
                    fontSize = 12.sp, color = H2Colors.textDim,
                )
            }
        },
    )
}

@Composable
fun SongInfoDialog(controller: AppController, state: AppState, onDismiss: () -> Unit) {
    val s = state.song
    var name by remember { mutableStateOf(s.name) }
    var author by remember { mutableStateOf(s.author) }
    var notes by remember { mutableStateOf(s.notes) }
    var license by remember { mutableStateOf(s.license) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Propriétés de la chanson") },
        confirmButton = {
            TextButton(onClick = {
                controller.setSongInfo(name, author, notes, license)
                onDismiss()
            }) { Text("OK") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annuler") } },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(name, { name = it }, Modifier.keepSpacebar(), label = { Text("Titre") }, singleLine = true)
                OutlinedTextField(author, { author = it }, Modifier.keepSpacebar(), label = { Text("Auteur") }, singleLine = true)
                OutlinedTextField(license, { license = it }, Modifier.keepSpacebar(), label = { Text("Licence") }, singleLine = true)
                OutlinedTextField(notes, { notes = it }, Modifier.keepSpacebar(), label = { Text("Notes") }, minLines = 3)
                Text("Fichier : ${state.songPath ?: "non enregistré"}", fontSize = 11.sp, color = H2Colors.textDim)
            }
        },
    )
}

@Composable
fun MidiDialog(controller: AppController, state: AppState, onDialog: (AppDialog) -> Unit, onDismiss: () -> Unit) {
    LaunchedEffect(Unit) { controller.refreshMidiInputs() }
    val cfg = state.midiSettings
    val monitor by controller.midiMonitor.collectAsState()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("MIDI et DR-101") },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Fermer") } },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Entrée MIDI", fontWeight = FontWeight.Bold)
                if (state.midiInputs.isEmpty()) {
                    Text(
                        "Aucune entrée MIDI détectée. Branchez la DR-101 en USB-C (adaptateur OTG sur téléphone) : " +
                            "elle est connectée automatiquement.",
                        fontSize = 13.sp,
                    )
                }
                for (d in state.midiInputs) {
                    val connected = state.midiConnected == d.name
                    ClickableRow(d.name, if (connected) "connectée — touchez pour déconnecter" else d.manufacturer.ifBlank { "touchez pour connecter" }, selected = connected) {
                        if (connected) controller.disconnectMidi() else controller.connectMidi(d.id)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ToggleButton("Actualiser", false, controller::refreshMidiInputs)
                    if (state.midiConnected != null) ToggleButton("Déconnecter", false, controller::disconnectMidi)
                }
                LabeledSwitch("Connecter la DR-101 dès son branchement", state.midiAutoConnect, controller::setMidiAutoConnect)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Canal", Modifier.weight(1f))
                    Dropdown(cfg.channel, (-1..15).toList(), { if (it < 0) "Tous" else "${it + 1}" }, { controller.setMidiSettings(cfg.copy(channel = it)) })
                }

                HorizontalDivider()
                Text("Pads de la DR-101", fontWeight = FontWeight.Bold)
                Text(
                    if (state.padMap.enabled) "Chaque pad de la DR-101 joue le pad de l'écran à la même place (${state.padMap.learnedCount}/16 appris)."
                    else "Les pads jouent l'instrument dont la note MIDI correspond (comme Hydrogen). Apprenez les 16 pads pour qu'ils suivent l'écran Pads et pour leur donner des actions (lecture, enregistrement…).",
                    fontSize = 12.sp, color = H2Colors.textDim,
                )
                ToggleButton("Régler les pads…", false, { onDialog(AppDialog.PAD_MAP) })

                HorizontalDivider()
                Text("Moniteur MIDI", fontWeight = FontWeight.Bold)
                MidiMonitorView(monitor, onClear = controller::clearMidiMonitor)

                HorizontalDivider()
                Text("Synchronisation (horloge MIDI)", fontWeight = FontWeight.Bold)
                LabeledSwitch("Suivre le tempo de l'horloge MIDI", cfg.clockSync, { controller.setMidiSettings(cfg.copy(clockSync = it)) })
                LabeledSwitch("Suivre Start / Stop / position", cfg.transportFollow, { controller.setMidiSettings(cfg.copy(transportFollow = it)) })
                LabeledSlider("Décalage", cfg.syncOffsetMs, { controller.setMidiSettings(cfg.copy(syncOffsetMs = it.roundToInt().toFloat())) }, -100f..100f, { "${it.roundToInt()} ms" })
                Text(
                    "La DR-101 n'a pas d'entrée MIDI et son manuel ne mentionne pas d'horloge : lancez un rythme sur la DR-101 " +
                        "et regardez la ligne « Horloge » du moniteur pour savoir si elle en envoie une.",
                    fontSize = 12.sp, color = H2Colors.textDim,
                )
                HorizontalDivider()
                Text("Sortie audio : ${state.audioDescription}", fontSize = 12.sp, color = if (state.audioOk) H2Colors.textDim else H2Colors.red)
            }
        },
    )
}

/** Ce que reçoit l'appli : notes, horloge, messages de transport. */
@Composable
fun MidiMonitorView(m: MidiMonitorState, onClear: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(
            "Notes reçues : ${m.notes}" + if (m.distinctNotes.isNotEmpty()) " (notes ${m.distinctNotes.joinToString()} ; canal ${m.channels.joinToString()})" else "",
            fontSize = 12.sp,
        )
        val clock = when {
            m.clockRunning -> "reçue" + (m.clockBpm?.let { ", environ ${MidiMonitor.formatBpm(it)} BPM" } ?: ", mesure du tempo…")
            m.clockPulses > 0 -> "reçue puis arrêtée (${m.clockPulses} impulsions" + (m.clockBpm?.let { ", ${MidiMonitor.formatBpm(it)} BPM" } ?: "") + ")"
            else -> "aucune reçue"
        }
        Text("Horloge : $clock", fontSize = 12.sp, color = if (m.clockRunning) H2Colors.green else H2Colors.text)
        Text("Start / Stop / position : ${m.startStop} — autres messages : ${m.other}", fontSize = 12.sp)
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(5.dp)).background(Color(20, 24, 30)).padding(6.dp),
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            if (m.events.isEmpty()) Text("Frappez un pad de la DR-101…", fontSize = 11.sp, color = H2Colors.textDim, fontFamily = FontFamily.Monospace)
            for (e in m.events.take(8)) {
                Text(e.text, fontSize = 11.sp, fontFamily = FontFamily.Monospace, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        ToggleButton("Effacer le moniteur", false, onClear)
    }
}

@Composable
fun AboutDialog(controller: AppController, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Hydrogenoid ${HydrogenoidVersion.label}") },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Fermer") } },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Boîte à rythmes compatible Hydrogen pour ${controller.platform.platformName}.")
                Text("Kits .h2drumkit, chansons .h2song, patterns .h2pattern, MIDI, export WAV.", fontSize = 13.sp)
                Text("Licence GPL v2 ou ultérieure. Inspiré d'Hydrogen (hydrogen-music.org).", fontSize = 13.sp)
                Text("Kits fournis : GMRockKit et TR808EmulationKit (GPL), issus d'Hydrogen.", fontSize = 12.sp, color = H2Colors.textDim)
                Text("Moteur : miniaudio, dr_wav, dr_flac, stb_vorbis, Oboe.", fontSize = 12.sp, color = H2Colors.textDim)
            }
        },
    )
}
