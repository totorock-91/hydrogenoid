package org.hydrogenoid.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.hydrogenoid.core.app.AppController
import org.hydrogenoid.core.app.AppState
import org.hydrogenoid.core.app.KitInfo
import org.hydrogenoid.core.format.GmDrums
import org.hydrogenoid.core.model.SampleSelection
import kotlin.math.roundToInt

@Composable
fun KitScreen(controller: AppController, state: AppState, modifier: Modifier = Modifier, onDialog: (AppDialog) -> Unit = {}) {
    BoxWithConstraints(modifier.background(H2Colors.window)) {
        if (maxWidth >= 760.dp) {
            Row(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f)) { KitList(controller, state, onDialog) }
                Box(Modifier.weight(1f)) { InstrumentEditor(controller, state) }
            }
        } else {
            var showEditor by remember { mutableStateOf(false) }
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().background(H2Colors.dark).padding(6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ToggleButton("Kits", !showEditor, { showEditor = false })
                    ToggleButton("Instrument", showEditor, { showEditor = true })
                }
                Box(Modifier.weight(1f)) {
                    if (showEditor) InstrumentEditor(controller, state) else KitList(controller, state, onDialog)
                }
            }
        }
    }
}

@Composable
private fun KitList(controller: AppController, state: AppState, onDialog: (AppDialog) -> Unit) {
    var confirmDelete by remember { mutableStateOf<KitInfo?>(null) }
    val currentKit = state.song.instruments.firstOrNull()?.drumkitName
    FullScreenColumn {
        SectionTitle("Kit de la chanson : ${currentKit ?: "aucun"}")
        if (state.missingSamples.isNotEmpty()) {
            Text(
                "${state.missingSamples.size} échantillon(s) manquant(s). Installez le kit « $currentKit » ou chargez-en un autre.",
                color = H2Colors.red, fontSize = 12.sp,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = controller::promptImportKit, colors = ButtonDefaults.buttonColors(containerColor = H2Colors.highlight)) {
                Text("Importer .h2drumkit / .zip", color = Color.Black)
            }
            OutlinedButton(onClick = controller::promptImportKitFolder) { Text("Importer un dossier") }
        }
        if (controller.onlineKitsAvailable) {
            OutlinedButton(onClick = { onDialog(AppDialog.ONLINE_KITS) }, modifier = Modifier.fillMaxWidth()) {
                Text("Kits en ligne d'hydrogen-music.org…")
            }
        }
        Text(
            "Les kits d'Hydrogen (.h2drumkit) s'importent tels quels : WAV, FLAC, OGG et AIFF sont lus. " +
                "« Charger » remplace les sons de la chanson ; les notes sont conservées.",
            fontSize = 12.sp, color = H2Colors.textDim,
        )
        for (kit in state.kits) {
            val active = kit.name == currentKit
            Panel(Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            kit.name, Modifier.weight(1f), fontWeight = FontWeight.Bold,
                            color = if (active) H2Colors.highlight else H2Colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        val origin = when {
                            kit.bundled -> "fourni"
                            kit.readOnly -> "Hydrogen"
                            else -> "importé"
                        }
                        Text(origin, fontSize = 11.sp, color = H2Colors.light)
                    }
                    Text(
                        listOf(kit.author, "${kit.instrumentCount} instruments", kit.license).filter { it.isNotBlank() }.joinToString(" · "),
                        fontSize = 12.sp, color = H2Colors.textDim, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ToggleButton(if (active) "Recharger" else "Charger", active, { controller.loadKit(kit) })
                        ToggleButton("Exporter", false, { controller.exportKit(kit) })
                        if (!kit.readOnly) ToggleButton("Supprimer", false, { confirmDelete = kit }, activeColor = H2Colors.red)
                    }
                }
            }
        }
        TextButton(onClick = controller::refreshKits) { Text("Actualiser la liste") }
    }
    confirmDelete?.let { kit ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Supprimer « ${kit.name} » ?") },
            text = { Text("Le kit importé sera effacé de l'application.") },
            confirmButton = {
                TextButton(onClick = {
                    controller.deleteKit(kit)
                    confirmDelete = null
                }) { Text("Supprimer", color = H2Colors.red) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Annuler") } },
        )
    }
}

/** Réglages de l'instrument sélectionné (éditeur d'instrument d'Hydrogen). */
@Composable
private fun InstrumentEditor(controller: AppController, state: AppState) {
    val index = state.selectedInstrument
    val inst = state.instrument
    if (inst == null) {
        EmptyHint("Aucun instrument")
        return
    }
    var renaming by remember { mutableStateOf(false) }
    var editingLayer by remember { mutableStateOf<Triple<Int, Int, Int>?>(null) }
    FullScreenColumn {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Dropdown(index, state.song.instruments.indices.toList(), { "${it + 1}. ${state.song.instruments[it].name}" }, controller::selectInstrument, minWidth = 160.dp)
            ToggleButton("Renommer", false, { renaming = true })
            IconButton2(H2Icons.Play, "Écouter", { controller.preview(index) }, size = 34.dp)
        }
        Panel(Modifier.fillMaxWidth()) {
            Column {
                SectionTitle("MIDI")
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Note", fontSize = 13.sp)
                    Stepper(
                        inst.midiOutNote.toString(),
                        { controller.updateInstrument(index) { it.copy(midiOutNote = (it.midiOutNote - 1).coerceAtLeast(0)) } },
                        { controller.updateInstrument(index) { it.copy(midiOutNote = (it.midiOutNote + 1).coerceAtMost(127)) } },
                    )
                    ToggleButton(if (state.midiLearn) "Frappez un pad…" else "Apprendre", state.midiLearn, { controller.setMidiLearn(!state.midiLearn) })
                }
                Text(GmDrums.NAMES[inst.midiOutNote] ?: "", fontSize = 11.sp, color = H2Colors.textDim)
                Text(
                    "Cette note sert à l'export MIDI et à jouer l'instrument depuis un contrôleur (pads de la DR-101).",
                    fontSize = 11.sp, color = H2Colors.light,
                )
            }
        }
        Panel(Modifier.fillMaxWidth()) {
            Column {
                SectionTitle("Son")
                LabeledSlider("Gain", inst.gain, { v -> controller.updateInstrument(index) { it.copy(gain = v) } }, 0f..5f, { formatDb(it) + " dB" })
                LabeledSlider("Hauteur", inst.pitchOffset, { v -> controller.updateInstrument(index) { it.copy(pitchOffset = (v * 10).roundToInt() / 10f) } }, -24f..24f, { "${it} dt" })
                LabeledSlider("Hauteur aléatoire", inst.randomPitchFactor, { v -> controller.updateInstrument(index) { it.copy(randomPitchFactor = v) } }, 0f..1f, ::formatPercent)
                LabeledSwitch("Sensible à la vélocité", inst.applyVelocity, { v -> controller.updateInstrument(index) { it.copy(applyVelocity = v) } })
                LabeledSwitch("Stop note (coupe la note précédente)", inst.isStopNote, { v -> controller.updateInstrument(index) { it.copy(isStopNote = v) } })
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Groupe d'étouffement", fontSize = 13.sp, modifier = Modifier.weight(1f))
                    Stepper(
                        if (inst.muteGroup < 0) "aucun" else inst.muteGroup.toString(),
                        { controller.updateInstrument(index) { it.copy(muteGroup = (it.muteGroup - 1).coerceAtLeast(-1)) } },
                        { controller.updateInstrument(index) { it.copy(muteGroup = it.muteGroup + 1) } },
                        width = 64.dp,
                    )
                }
                Text("Ex. : charleston ouverte et fermée dans le même groupe.", fontSize = 11.sp, color = H2Colors.light)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Choix de l'échantillon", fontSize = 13.sp, modifier = Modifier.weight(1f))
                    Dropdown(
                        inst.sampleSelection, SampleSelection.entries,
                        { when (it) { SampleSelection.VELOCITY -> "Vélocité"; SampleSelection.ROUND_ROBIN -> "Tour de rôle"; SampleSelection.RANDOM -> "Aléatoire" } },
                        { v -> controller.updateInstrument(index) { it.copy(sampleSelection = v) } },
                    )
                }
            }
        }
        Panel(Modifier.fillMaxWidth()) {
            Column {
                SectionTitle("Enveloppe ADSR")
                LabeledSlider("Attaque", inst.attack.toFloat(), { v -> controller.updateInstrument(index) { it.copy(attack = v.roundToInt()) } }, 0f..100000f, { msText(it) })
                LabeledSlider("Déclin", inst.decay.toFloat(), { v -> controller.updateInstrument(index) { it.copy(decay = v.roundToInt()) } }, 0f..100000f, { msText(it) })
                LabeledSlider("Maintien", inst.sustain, { v -> controller.updateInstrument(index) { it.copy(sustain = v) } }, 0f..1f, ::formatPercent)
                LabeledSlider("Relâchement", inst.release.toFloat(), { v -> controller.updateInstrument(index) { it.copy(release = v.roundToInt()) } }, 256f..100256f, { msText(it) })
            }
        }
        Panel(Modifier.fillMaxWidth()) {
            Column {
                SectionTitle("Filtre passe-bas résonant")
                LabeledSwitch("Actif", inst.filterActive, { v -> controller.updateInstrument(index) { it.copy(filterActive = v) } })
                LabeledSlider("Coupure", inst.filterCutoff, { v -> controller.updateInstrument(index) { it.copy(filterCutoff = v) } }, 0f..1f, ::formatPercent, enabled = inst.filterActive)
                LabeledSlider("Résonance", inst.filterResonance, { v -> controller.updateInstrument(index) { it.copy(filterResonance = v) } }, 0f..1f, ::formatPercent, enabled = inst.filterActive)
            }
        }
        Panel(Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                SectionTitle("Couches d'échantillons (${inst.layerCount})")
                for ((ci, component) in inst.components.withIndex()) {
                    if (inst.components.size > 1) Text("Composant ${ci + 1}", fontSize = 12.sp, color = H2Colors.textDim)
                    for ((li, layer) in component.layers.withIndex()) {
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)).background(H2Colors.base).padding(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(layer.filename.substringAfterLast('/'), Modifier.weight(1f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (layer.sampleEdit?.isModified == true) Text("édité", fontSize = 11.sp, color = H2Colors.highlight)
                            Text("${(layer.minVelocity * 127).roundToInt()}–${(layer.maxVelocity * 127).roundToInt()}", fontSize = 11.sp, color = H2Colors.textDim)
                            ToggleButton("Éditer", false, { editingLayer = Triple(index, ci, li) }, height = 28.dp)
                        }
                        Box(Modifier.fillMaxWidth().padding(horizontal = 6.dp)) {
                            Box(
                                Modifier.fillMaxWidth(layer.maxVelocity.coerceIn(0.01f, 1f)).padding(start = 0.dp).clip(RoundedCornerShape(2.dp))
                                    .background(H2Colors.darker),
                            ) {
                                Box(
                                    Modifier.fillMaxWidth(((layer.maxVelocity - layer.minVelocity) / layer.maxVelocity.coerceAtLeast(0.01f)).coerceIn(0f, 1f))
                                        .align(Alignment.CenterEnd).background(H2Colors.noteColor(layer.maxVelocity)).padding(vertical = 2.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
    editingLayer?.let { (ins, ci, li) ->
        SampleEditorDialog(controller, state, ins, ci, li) { editingLayer = null }
    }
    if (renaming) {
        TextInputDialog("Nom de l'instrument", inst.name, onDismiss = { renaming = false }) {
            controller.renameInstrument(index, it)
            renaming = false
        }
    }
}

/** Les durées d'Hydrogen sont en trames d'échantillon (44,1 kHz pour la plupart des kits). */
private fun msText(frames: Float): String = "${(frames / 44.1f).roundToInt()} ms"

@Composable
fun ClickableRow(text: String, sub: String = "", selected: Boolean = false, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(if (selected) H2Colors.base else H2Colors.dark)
            .clickable(onClick = onClick).padding(10.dp),
    ) {
        Text(text, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (sub.isNotEmpty()) Text(sub, fontSize = 11.sp, color = H2Colors.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
