package org.hydrogenoid.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.hydrogenoid.core.app.AppController
import org.hydrogenoid.core.app.AppState
import org.hydrogenoid.core.model.PlaybackMode
import kotlin.math.roundToInt

@Composable
fun TransportBar(controller: AppController, state: AppState, compact: Boolean, onDialog: (AppDialog) -> Unit, narrow: Boolean = false) {
    val song = state.song
    val title = (if (state.modified) "• " else "") + song.name
    if (compact) {
        Column(Modifier.fillMaxWidth().background(H2Colors.darker).padding(horizontal = 6.dp, vertical = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                MainMenu(controller, state, onDialog)
                TransportButtons(controller, state)
                Spacer(Modifier.weight(1f))
                BpmControl(controller, state, narrow)
            }
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                ModeSwitch(controller, song.mode)
                // Écran étroit (moins de 380 dp) : boucle en icône pour garder de la place.
                if (narrow) IconButton2(H2Icons.Loop, "Boucle", controller::toggleLoop, active = song.loopEnabled, size = 34.dp)
                else ToggleButton("Boucle", song.loopEnabled, controller::toggleLoop)
                IconButton2(H2Icons.Metronome, "Métronome", controller::toggleMetronome, active = state.metronomeOn, size = 34.dp)
                PositionDisplay(controller, Modifier.weight(1f))
                IconButton2(H2Icons.Undo, "Annuler", controller::undo, enabled = state.canUndo, size = 34.dp)
                IconButton2(H2Icons.Redo, "Rétablir", controller::redo, enabled = state.canRedo, size = 34.dp)
            }
        }
    } else {
        Row(
            Modifier.fillMaxWidth().background(H2Colors.darker).horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            MainMenu(controller, state, onDialog)
            Text(
                title, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1,
                modifier = Modifier.widthIn(max = 180.dp).clickable { onDialog(AppDialog.SONG_INFO) },
            )
            TransportButtons(controller, state)
            ToggleButton("Boucle", song.loopEnabled, controller::toggleLoop)
            IconButton2(H2Icons.Metronome, "Métronome", controller::toggleMetronome, active = state.metronomeOn)
            ModeSwitch(controller, song.mode)
            BpmControl(controller, state)
            PositionDisplay(controller, Modifier.width(150.dp))
            IconButton2(H2Icons.Undo, "Annuler", controller::undo, enabled = state.canUndo)
            IconButton2(H2Icons.Redo, "Rétablir", controller::redo, enabled = state.canRedo)
            MidiIndicator(controller, state, onClick = { onDialog(AppDialog.MIDI) })
        }
    }
}

@Composable
private fun TransportButtons(controller: AppController, state: AppState) {
    val transport by controller.transport.collectAsState()
    IconButton2(H2Icons.Stop, "Arrêt et retour au début", controller::stop)
    IconButton2(
        if (transport.playing) H2Icons.Pause else H2Icons.Play, "Lecture",
        controller::togglePlay, active = transport.playing, activeColor = H2Colors.green,
    )
    IconButton2(
        H2Icons.Record, "Enregistrement", controller::toggleRecording,
        active = state.recording, activeColor = H2Colors.red, tint = H2Colors.red,
    )
}

@Composable
private fun ModeSwitch(controller: AppController, mode: PlaybackMode) {
    Row(Modifier.clip(RoundedCornerShape(6.dp))) {
        ToggleButton("Pattern", mode == PlaybackMode.PATTERN, { controller.setMode(PlaybackMode.PATTERN) })
        ToggleButton("Chanson", mode == PlaybackMode.SONG, { controller.setMode(PlaybackMode.SONG) })
    }
}

@Composable
private fun BpmControl(controller: AppController, state: AppState, narrow: Boolean = false) {
    val transport by controller.transport.collectAsState()
    var editing by remember { mutableStateOf(false) }
    val shown = if (transport.clockLocked || (transport.playing && state.song.isTimelineActivated)) transport.bpm else state.song.bpm
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (narrow) {
            // Sans boutons − / + : on touche la valeur pour saisir le tempo.
            ToggleButton(formatBpm(shown), false, { editing = true }, minWidth = 52.dp)
        } else {
            Stepper(
                value = formatBpm(shown),
                onMinus = { controller.setBpm(state.song.bpm - 1f) },
                onPlus = { controller.setBpm(state.song.bpm + 1f) },
                onValueClick = { editing = true },
                width = 62.dp,
            )
        }
        Spacer(Modifier.width(4.dp))
        ToggleButton("TAP", false, controller::tapTempo, minWidth = 40.dp)
    }
    if (editing) {
        var text by remember { mutableStateOf(formatBpm(state.song.bpm)) }
        AlertDialog(
            onDismissRequest = { editing = false },
            title = { Text("Tempo (BPM)") },
            text = {
                OutlinedTextField(
                    value = text, onValueChange = { text = it }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    text.replace(',', '.').toFloatOrNull()?.let { controller.setBpm(it) }
                    editing = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { editing = false }) { Text("Annuler") } },
        )
    }
}

fun formatBpm(bpm: Float): String {
    val r = (bpm * 10).roundToInt()
    return if (r % 10 == 0) (r / 10).toString() else "${r / 10}.${r % 10}"
}

/** Position : colonne (mode chanson) puis mesure.temps.sous-division. */
@Composable
private fun PositionDisplay(controller: AppController, modifier: Modifier = Modifier) {
    val t by controller.transport.collectAsState()
    val beat = (t.tickInColumn / 48.0).toInt()
    val sub = ((t.tickInColumn % 48.0) / 12.0).toInt()
    val text = if (t.mode == PlaybackMode.SONG) {
        if (t.column >= 0) "Col ${t.column + 1} · ${beat + 1}.${sub + 1}" else "Col – · –"
    } else {
        "${beat + 1}.${sub + 1}"
    }
    Box(
        modifier.height(34.dp).clip(RoundedCornerShape(5.dp)).background(Color(20, 24, 30)).padding(horizontal = 8.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        if (t.countInBeats > 0) {
            // Décompte avant une prise : temps restants.
            Text("Décompte ${t.countInBeats}", fontFamily = FontFamily.Monospace, color = H2Colors.red, fontSize = 14.sp, maxLines = 1)
        } else {
            Text(
                text + if (t.clockLocked) "  ⏱" else "", fontFamily = FontFamily.Monospace,
                color = if (t.playing) H2Colors.highlight else H2Colors.textDim, fontSize = 14.sp, maxLines = 1,
            )
        }
    }
}

/** Témoin MIDI : vert si la DR-101 est connectée, orange à chaque frappe reçue. */
@Composable
private fun MidiIndicator(controller: AppController, state: AppState, onClick: () -> Unit) {
    val connected = state.midiConnected != null
    val flash by controller.padFlash.collectAsState()
    var lit by remember { mutableStateOf(false) }
    LaunchedEffect(flash?.serial) {
        if (flash != null) {
            lit = true
            try {
                delay(100)
            } finally {
                lit = false
            }
        }
    }
    IconButton2(
        H2Icons.Midi, if (connected) "MIDI : ${state.midiConnected}" else "MIDI", onClick,
        active = connected || lit, activeColor = if (lit) H2Colors.highlight else H2Colors.green,
    )
}

@Composable
private fun MainMenu(controller: AppController, state: AppState, onDialog: (AppDialog) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton2(H2Icons.Menu, "Menu", { open = true })
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            @Composable
            fun item(label: String, action: () -> Unit) = DropdownMenuItem(
                text = { Text(label) },
                onClick = {
                    open = false
                    action()
                },
            )
            val guard = LocalReplaceGuard.current
            item("Nouvelle chanson") { guard(controller::newSong) }
            item("Ouvrir…") { onDialog(AppDialog.OPEN_SONG) }
            item("Enregistrer") { controller.saveSong() }
            item("Propriétés de la chanson…") { onDialog(AppDialog.SONG_INFO) }
            HorizontalDivider()
            item("Exporter l'audio (WAV)…") { onDialog(AppDialog.EXPORT_AUDIO) }
            item("Exporter le .h2song…", controller::exportSong)
            item("Exporter en MIDI…") { controller.exportMidi(multiTrack = true) }
            item("Importer un fichier MIDI…", controller::promptImportMidi)
            item("Importer un pattern (.h2pattern)…", controller::promptImportPattern)
            item("Exporter le pattern…", controller::exportPattern)
            HorizontalDivider()
            item("MIDI et DR-101…") { onDialog(AppDialog.MIDI) }
            item("Pads de la DR-101…") { onDialog(AppDialog.PAD_MAP) }
            if (controller.onlineKitsAvailable) item("Kits en ligne (hydrogen-music.org)…") { onDialog(AppDialog.ONLINE_KITS) }
            if (controller.onlineLibraryAvailable) item("Patterns et chansons en ligne…") { onDialog(AppDialog.ONLINE_LIBRARY) }
            item("Journal de session…") { onDialog(AppDialog.JOURNAL) }
            item("Préférences…") { onDialog(AppDialog.PREFERENCES) }
            item("À propos…") { onDialog(AppDialog.ABOUT) }
        }
    }
}
