package org.hydrogenoid.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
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
import org.hydrogenoid.core.format.GmDrums

/**
 * Pads tactiles 4×4 (comme la DR-101) : la vélocité dépend de la hauteur de
 * la frappe dans le pad (en haut = fort), ou d'une valeur fixe. Multitouche.
 * En enregistrement, les frappes sont quantifiées sur la grille du pattern.
 * Les frappes reçues de la DR-101 font clignoter le pad correspondant.
 */
@Composable
fun PadsScreen(controller: AppController, state: AppState, modifier: Modifier = Modifier, onDialog: (AppDialog) -> Unit = {}) {
    val instruments = state.song.instruments
    var fixedVelocity by remember { mutableStateOf(false) }
    var velocity by remember { mutableFloatStateOf(0.8f) }
    val pages = ((instruments.size + 15) / 16).coerceAtLeast(1)
    val page = state.padPage.coerceIn(0, pages - 1)
    val flash by controller.padFlash.collectAsState()
    val map = state.padMap

    Column(modifier.background(H2Colors.window).padding(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            ToggleButton("DR-101", state.midiConnected != null, { onDialog(AppDialog.PAD_MAP) }, activeColor = H2Colors.green)
            if (pages > 1) {
                for (p in 0 until pages) ToggleButton("${p * 16 + 1}–${minOf((p + 1) * 16, instruments.size)}", page == p, { controller.setPadPage(p) })
            }
            ToggleButton("Vélocité fixe", fixedVelocity, { fixedVelocity = !fixedVelocity })
            if (fixedVelocity) {
                Box(Modifier.width(180.dp)) {
                    LabeledSlider("", velocity, { velocity = it }, 0.05f..1f, ::formatPercent)
                }
            } else {
                Text("haut = fort, bas = doux", fontSize = 12.sp, color = H2Colors.textDim)
            }
            if (state.recording) Text("● ENREGISTREMENT", color = H2Colors.red, fontWeight = FontWeight.Bold, fontSize = 12.sp)
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val landscape = maxWidth > maxHeight
            val cols = if (landscape) 8 else 4
            val rows = 16 / cols
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                // Comme la DR-101 : le pad 1 est en bas à gauche.
                for (r in rows - 1 downTo 0) {
                    Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (c in 0 until cols) {
                            val pad = r * cols + c
                            val index = page * 16 + pad
                            val action = if (map.enabled) map.actions[pad] else PadAction.SOUND
                            Box(Modifier.weight(1f).fillMaxHeight()) {
                                if (action != PadAction.SOUND || index < instruments.size) {
                                    Pad(
                                        number = pad + 1,
                                        name = if (action != PadAction.SOUND) padActionLabel(state, pad) else instruments[index].name,
                                        sub = if (action != PadAction.SOUND) action.label else {
                                            val note = instruments[index].midiOutNote
                                            val learned = map.notes[pad].takeIf { map.enabled && it >= 0 }
                                            "MIDI $note" + (GmDrums.NAMES[note]?.let { "\n$it" } ?: "") + (learned?.let { "\nDR-101 : note $it" } ?: "")
                                        },
                                        selected = action == PadAction.SOUND && index == state.selectedInstrument,
                                        isAction = action != PadAction.SOUND,
                                        flash = flash?.takeIf { it.pad == pad },
                                        onHit = { relY ->
                                            val v = if (fixedVelocity) velocity else (1f - relY).coerceIn(0.05f, 1f)
                                            controller.padPressed(pad, v)
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Pad(number: Int, name: String, sub: String, selected: Boolean, isAction: Boolean, flash: PadFlash?, onHit: (Float) -> Unit) {
    var pressed by remember { mutableStateOf(false) }
    var lastVelocity by remember { mutableFloatStateOf(0f) }
    var remote by remember { mutableStateOf(false) }
    val hit by rememberUpdatedState(onHit)
    // Frappe venue de la DR-101 : le pad s'allume brièvement.
    LaunchedEffect(flash?.serial) {
        if (flash != null) {
            lastVelocity = flash.velocity
            remote = true
            // Éteint aussi si une autre frappe interrompt l'attente (effet annulé).
            try {
                delay(140)
            } finally {
                remote = false
            }
        }
    }
    val base = when {
        isAction -> H2Colors.accent
        selected -> H2Colors.base
        else -> H2Colors.dark
    }
    val lit = pressed || remote
    val color = if (lit) lerp(H2Colors.highlight, H2Colors.red, lastVelocity) else base
    Box(
        Modifier.fillMaxSize().clip(RoundedCornerShape(10.dp)).background(color)
            .border(2.dp, if (selected) H2Colors.highlight else H2Colors.darker, RoundedCornerShape(10.dp))
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val rel = (down.position.y / size.height).coerceIn(0f, 1f)
                    lastVelocity = 1f - rel
                    pressed = true
                    hit(rel)
                    down.consume()
                    waitForUpOrCancellation()
                    pressed = false
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        // Numéro du pad, comme sur la DR-101 (1 en bas à gauche).
        Text(
            "$number", fontSize = 10.sp, color = if (lit) Color.Black else H2Colors.light,
            modifier = Modifier.align(Alignment.TopStart).padding(start = 6.dp, top = 3.dp),
        )
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                name, fontSize = 14.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, maxLines = 2,
                overflow = TextOverflow.Ellipsis, color = if (lit) Color.Black else H2Colors.text,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            Text(
                sub, fontSize = 9.sp, textAlign = TextAlign.Center,
                color = if (lit) Color.Black else H2Colors.light, maxLines = 3,
            )
        }
    }
}
