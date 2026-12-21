package org.hydrogenoid.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.hydrogenoid.core.app.AppController
import org.hydrogenoid.core.app.AppState
import org.hydrogenoid.core.app.PadAction
import org.hydrogenoid.core.app.PadFlash
import org.hydrogenoid.core.app.PadMap

/**
 * Réglage des pads de la DR-101 : apprentissage des notes (frapper les 16 pads
 * dans l'ordre) et actions de pilotage (lecture, enregistrement…).
 */
@Composable
fun PadMapDialog(controller: AppController, state: AppState, onDismiss: () -> Unit) {
    val flash by controller.padFlash.collectAsState()
    val learn = state.padLearn
    val map = state.padMap
    var menuPad by remember { mutableStateOf<Int?>(null) }
    val close = {
        if (state.padLearn != null) controller.finishPadLearn(keep = true)
        onDismiss()
    }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Pads de la DR-101") },
        confirmButton = { TextButton(onClick = close) { Text("Fermer") } },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    state.midiConnected?.let { "Entrée MIDI : $it" } ?: "Aucune entrée MIDI connectée : branchez la DR-101 en USB-C.",
                    fontSize = 12.sp, color = if (state.midiConnected != null) H2Colors.green else H2Colors.red,
                )
                if (learn != null) {
                    Text(
                        "Frappez sur la DR-101 le pad n° ${learn.pad + 1}, celui qui est à la même place que le pad allumé ci-dessous.",
                        fontSize = 13.sp, color = H2Colors.highlight, fontWeight = FontWeight.SemiBold,
                    )
                } else {
                    Text(
                        "Touchez un pad pour lui donner une action. Pad 1 = en bas à gauche, comme sur la DR-101.",
                        fontSize = 12.sp, color = H2Colors.textDim,
                    )
                }
                PadGrid(state, flash, learnPad = learn?.pad) { pad ->
                    if (learn != null) controller.startPadLearn(fromPad = pad) else menuPad = pad
                }
                if (learn != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ToggleButton("Précédent", false, controller::padLearnBack)
                        ToggleButton("Passer", false, controller::padLearnSkip)
                        ToggleButton("Terminer", true, { controller.finishPadLearn(keep = true) })
                    }
                    ToggleButton("Annuler l'apprentissage", false, { controller.finishPadLearn(keep = false) }, activeColor = H2Colors.red)
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ToggleButton(if (map.learnedCount == 0) "Apprendre les 16 pads" else "Réapprendre", true, { controller.startPadLearn(0) })
                        if (map.learnedCount > 0) ToggleButton("Tout effacer", false, controller::clearPadMap)
                    }
                }
                if (map.learnedCount > 0) {
                    LabeledSwitch("Utiliser les pads appris (${map.learnedCount}/16)", map.enabled, controller::setPadMapEnabled)
                }
                val pages = ((state.song.instruments.size + PadMap.PAD_COUNT - 1) / PadMap.PAD_COUNT).coerceAtLeast(1)
                if (pages > 1) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Instruments joués", fontSize = 13.sp, modifier = Modifier.weight(1f))
                        for (p in 0 until pages) {
                            ToggleButton(
                                "${p * 16 + 1}–${minOf((p + 1) * 16, state.song.instruments.size)}", state.padPage == p,
                                { controller.setPadPage(p) },
                            )
                        }
                    }
                }
                HorizontalDivider()
                Text(
                    "Sans pads appris, la DR-101 joue l'instrument dont la note MIDI correspond (Kit › Instrument › Apprendre), " +
                        "comme dans Hydrogen. Avec les pads appris, chaque pad de la DR-101 joue le pad de l'écran situé à la " +
                        "même place, quel que soit son réglage « MIDI Out Map » ; un pad peut aussi lancer la lecture, " +
                        "l'enregistrement, le tap tempo ou changer de pattern.",
                    fontSize = 11.sp, color = H2Colors.textDim,
                )
            }
        },
    )
    menuPad?.let { pad ->
        AlertDialog(
            onDismissRequest = { menuPad = null },
            title = { Text("Pad ${pad + 1}" + (map.notes[pad].takeIf { it >= 0 }?.let { " — note $it" } ?: "")) },
            confirmButton = { TextButton(onClick = { menuPad = null }) { Text("Fermer") } },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (action in PadAction.entries) {
                        if (action == PadAction.SELECT_PATTERN) continue
                        val label = if (action == PadAction.SOUND) "Son du pad (${padSoundName(state, pad)})" else action.label
                        ClickableRow(label, selected = map.actions[pad] == action) {
                            controller.setPadAction(pad, action)
                            menuPad = null
                        }
                    }
                    HorizontalDivider()
                    Text("Jouer un pattern (en fin de mesure, comme dans Hydrogen)", fontSize = 12.sp, color = H2Colors.textDim)
                    for ((index, pattern) in state.song.patterns.withIndex()) {
                        val chosen = map.actions[pad] == PadAction.SELECT_PATTERN && map.patterns[pad] == index
                        ClickableRow("▸ ${pattern.name}", selected = chosen) {
                            controller.setPadPattern(pad, index)
                            menuPad = null
                        }
                    }
                    HorizontalDivider()
                    ClickableRow("Réapprendre ce pad", "puis frappez-le sur la DR-101") {
                        controller.startPadLearn(fromPad = pad)
                        menuPad = null
                    }
                    if (!map.enabled && map.learnedCount > 0) {
                        Text("Les actions ne servent que si « Utiliser les pads appris » est activé.", fontSize = 11.sp, color = H2Colors.red)
                    }
                }
            },
        )
    }
}

private fun padSoundName(state: AppState, pad: Int): String =
    state.song.instruments.getOrNull(state.padPage * PadMap.PAD_COUNT + pad)?.name ?: "aucun"

/** Libellé court de l'action d'un pad (« ▸ Couplet » pour un pattern). */
fun padActionLabel(state: AppState, pad: Int): String {
    val map = state.padMap
    val action = map.actions[pad]
    if (action != PadAction.SELECT_PATTERN) return action.short
    return "▸ " + (state.song.patterns.getOrNull(map.patterns[pad])?.name ?: "?")
}

/** Grille 4×4 à l'image de la DR-101 (pad 1 en bas à gauche). */
@Composable
private fun PadGrid(state: AppState, flash: PadFlash?, learnPad: Int?, onClick: (Int) -> Unit) {
    val map = state.padMap
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for (row in 3 downTo 0) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for (col in 0 until 4) {
                    val pad = row * 4 + col
                    var lit by remember { mutableStateOf(0f) }
                    LaunchedEffect(flash?.serial) {
                        if (flash != null && flash.pad == pad) {
                            lit = flash.velocity.coerceIn(0.3f, 1f)
                            try {
                                delay(160)
                            } finally {
                                lit = 0f
                            }
                        } else {
                            lit = 0f
                        }
                    }
                    val action = map.actions[pad]
                    val learning = learnPad == pad
                    val base = when {
                        learning -> H2Colors.highlight
                        action != PadAction.SOUND && map.enabled -> H2Colors.accent
                        else -> H2Colors.dark
                    }
                    val color = if (lit > 0f) lerp(H2Colors.highlight, H2Colors.red, lit) else base
                    val textColor = if (learning || lit > 0f) Color.Black else H2Colors.text
                    Box(
                        Modifier.weight(1f).aspectRatio(0.95f).clip(RoundedCornerShape(7.dp)).background(color)
                            .border(1.dp, if (learning) Color.White else H2Colors.darker, RoundedCornerShape(7.dp))
                            .clickable { onClick(pad) }.padding(2.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                            Text("${pad + 1}", fontSize = 12.sp, lineHeight = 14.sp, fontWeight = FontWeight.Bold, color = textColor)
                            Text(
                                if (map.notes[pad] >= 0) "note ${map.notes[pad]}" else "—",
                                fontSize = 9.sp, lineHeight = 11.sp, color = textColor, maxLines = 1,
                            )
                            Text(
                                if (action != PadAction.SOUND) padActionLabel(state, pad) else padSoundName(state, pad),
                                fontSize = 9.sp, lineHeight = 11.sp, color = textColor, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
            }
        }
    }
}
