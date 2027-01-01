package org.hydrogenoid.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.hydrogenoid.core.app.AppController
import org.hydrogenoid.core.app.AppState
import org.hydrogenoid.core.app.SampleMarker
import org.hydrogenoid.core.app.SampleMarkers
import org.hydrogenoid.core.engine.SampleOverview
import org.hydrogenoid.core.model.SampleEdit
import kotlin.math.abs
import kotlin.math.roundToInt

/** Échelle des enveloppes de l'éditeur d'Hydrogen : 841 de large, volume 0–91, panoramique 0–90. */
private const val ENV_WIDTH = 841
private const val VOLUME_MAX = 91
private const val PAN_MAX = 90

/**
 * Éditeur d'échantillons, comme celui d'Hydrogen : début, boucle et fin sur la forme d'onde
 * d'origine, mode et nombre de boucles, enveloppes de volume et de panoramique sur le résultat.
 * Les réglages sont enregistrés dans la chanson (.h2song) et joués comme dans Hydrogen.
 */
@Composable
fun SampleEditorDialog(
    controller: AppController,
    state: AppState,
    instrument: Int,
    component: Int,
    layer: Int,
    onDismiss: () -> Unit,
) {
    val inst = state.song.instruments.getOrNull(instrument)
    val layerData = inst?.components?.getOrNull(component)?.layers?.getOrNull(layer)
    if (layerData == null) {
        LaunchedEffect(Unit) { onDismiss() }   // couche disparue (kit changé, annulation…)
        return
    }
    val initial = remember { layerData.sampleEdit }
    var edit by remember { mutableStateOf(initial ?: SampleEdit()) }
    var original by remember { mutableStateOf<SampleOverview?>(null) }
    var result by remember { mutableStateOf<SampleOverview?>(null) }
    var unreadable by remember { mutableStateOf(false) }
    var editingPan by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        val o = controller.layerOverview(instrument, component, layer, null)
        original = o
        unreadable = o == null
        if (o != null) edit = SampleMarkers.normalized(edit, o.frames)
    }
    // Résultat recalculé par le moteur (boucles puis enveloppes), un peu après le dernier geste.
    LaunchedEffect(edit, original) {
        if (original == null) return@LaunchedEffect
        delay(120)
        result = controller.layerOverview(instrument, component, layer, edit)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Éditeur d'échantillon") },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Fermer") } },
        dismissButton = {
            TextButton(onClick = {
                controller.setLayerEdit(instrument, component, layer, initial)
                onDismiss()
            }) { Text("Annuler les changements") }
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val o = original
                when {
                    unreadable -> Text("Échantillon introuvable ou illisible.", color = H2Colors.red)
                    o == null -> Text("Lecture de l'échantillon…", fontSize = 12.sp, color = H2Colors.textDim)
                    else -> {
                        Text(
                            "${inst.name} · ${layerData.filename.substringAfterLast('/')}",
                            fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            "${o.frames} trames, ${formatSeconds(o.seconds)} à ${o.sampleRate} Hz · " +
                                "glissez en haut le début (vert) et la fin (rouge), en bas la boucle (jaune)",
                            fontSize = 12.sp, color = H2Colors.textDim,
                        )
                        MarkerWaveform(o, edit) { edit = it }
                        Text("Boucle : sens et nombre de passages en plus", fontSize = 12.sp, color = H2Colors.textDim)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Dropdown(
                                edit.mode, listOf("forward", "reverse", "pingpong"),
                                { when (it) { "reverse" -> "arrière"; "pingpong" -> "aller-retour"; else -> "avant" } },
                                { edit = edit.copy(mode = it) },
                            )
                            Stepper(
                                "×${edit.loops}",
                                { edit = edit.copy(loops = (edit.loops - 1).coerceAtLeast(0)) },
                                { edit = edit.copy(loops = (edit.loops + 1).coerceAtMost(99)) },
                            )
                        }
                        HorizontalDividerThin()
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Enveloppe", Modifier.weight(1f), fontWeight = FontWeight.Bold)
                            ToggleButton("Volume", !editingPan, { editingPan = false })
                            ToggleButton("Panoramique", editingPan, { editingPan = true })
                        }
                        Text(
                            "Touchez pour ajouter un point, faites-le glisser pour le déplacer, appui long pour le retirer." +
                                if (editingPan) " En haut : à gauche ; en bas : à droite." else " En haut : volume plein.",
                            fontSize = 12.sp, color = H2Colors.textDim,
                        )
                        EnvelopeWaveform(result ?: o, edit, editingPan) { edit = it }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            ToggleButton("Effacer l'enveloppe", false, {
                                edit = if (editingPan) edit.copy(panEnvelope = emptyList()) else edit.copy(volumeEnvelope = emptyList())
                            })
                            ToggleButton("Réinitialiser", false, {
                                edit = SampleEdit(endFrame = o.frames)
                            })
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            ToggleButton("Appliquer et écouter", true, {
                                controller.setLayerEdit(instrument, component, layer, SampleMarkers.toSave(edit, o.frames), listen = true)
                            })
                        }
                        Text(
                            "Réglages enregistrés dans la chanson et joués comme dans Hydrogen (l'étirement Rubber Band " +
                                "n'est pas pris en charge).",
                            fontSize = 11.sp, color = H2Colors.textDim,
                        )
                    }
                }
            }
        },
    )
}

@Composable
private fun HorizontalDividerThin() = androidx.compose.material3.HorizontalDivider(color = H2Colors.darker)

private fun formatSeconds(s: Float): String = ((s * 100).roundToInt() / 100.0).toString().replace('.', ',') + " s"

private fun DrawScope.drawWave(o: SampleOverview, color: Color) {
    val n = o.min.size
    if (n == 0) return
    val mid = size.height / 2
    val peak = (o.max.maxOrNull() ?: 1f).coerceAtLeast(-(o.min.minOrNull() ?: -1f)).coerceAtLeast(1e-4f)
    for (i in 0 until n) {
        val x = (i + 0.5f) * size.width / n
        drawLine(color, Offset(x, mid - o.max[i] / peak * mid * 0.95f), Offset(x, mid - o.min[i] / peak * mid * 0.95f), strokeWidth = 1.5f)
    }
}

/** Forme d'onde d'origine et repères à faire glisser : début et fin par le haut, boucle par le bas. */
@Composable
private fun MarkerWaveform(o: SampleOverview, edit: SampleEdit, onChange: (SampleEdit) -> Unit) {
    val current by rememberUpdatedState(edit)
    val change by rememberUpdatedState(onChange)
    var dragging by remember { mutableStateOf<SampleMarker?>(null) }
    Canvas(
        Modifier.fillMaxWidth().height(110.dp)
            .pointerInput(o) {
                fun frameAt(x: Float) = (x / size.width * o.frames).roundToInt().coerceIn(0, o.frames)
                detectDragGestures(
                    onDragStart = { p -> dragging = SampleMarkers.pick(current, frameAt(p.x), lowerHalf = p.y > size.height / 2) },
                    onDragEnd = { dragging = null },
                    onDragCancel = { dragging = null },
                ) { pointer, _ ->
                    dragging?.let { change(SampleMarkers.move(current, it, frameAt(pointer.position.x))) }
                }
            },
    ) {
        drawRect(H2Colors.darker)
        drawWave(o, H2Colors.light)
        val w = size.width
        fun xOf(frame: Int) = frame.toFloat() / o.frames.coerceAtLeast(1) * w
        // Hors de [début, fin] : non joué.
        drawRect(Color.Black.copy(alpha = 0.45f), Offset.Zero, Size(xOf(edit.startFrame), size.height))
        drawRect(Color.Black.copy(alpha = 0.45f), Offset(xOf(edit.endFrame), 0f), Size(w - xOf(edit.endFrame), size.height))
        // Poignée du côté où elle se tire, dans la moitié où elle se prend.
        val grip = Size(9.dp.toPx(), 14.dp.toPx())
        fun marker(frame: Int, color: Color, top: Boolean, toTheLeft: Boolean = false, dashes: PathEffect? = null) {
            val x = xOf(frame)
            drawLine(color, Offset(x, 0f), Offset(x, size.height), strokeWidth = 3f, pathEffect = dashes)
            val left = (if (toTheLeft) x - grip.width else x).coerceIn(0f, w - grip.width)
            drawRect(color, Offset(left, if (top) 0f else size.height - grip.height), grip)
        }
        marker(edit.startFrame, H2Colors.green, top = true)
        marker(edit.loopFrame, H2Colors.highlight, top = false, dashes = PathEffect.dashPathEffect(floatArrayOf(8f, 6f)))
        marker(edit.endFrame, H2Colors.red, top = true, toTheLeft = true)
    }
}

/** Forme d'onde du résultat et enveloppe éditable (volume ou panoramique). */
@Composable
private fun EnvelopeWaveform(o: SampleOverview, edit: SampleEdit, pan: Boolean, onChange: (SampleEdit) -> Unit) {
    val current by rememberUpdatedState(edit)
    val change by rememberUpdatedState(onChange)
    val maxValue = if (pan) PAN_MAX else VOLUME_MAX
    var dragging by remember { mutableStateOf(-1) }
    fun points(e: SampleEdit) = if (pan) e.panEnvelope else e.volumeEnvelope
    fun withPoints(e: SampleEdit, p: List<Pair<Int, Int>>) =
        if (pan) e.copy(panEnvelope = p.sortedBy { it.first }) else e.copy(volumeEnvelope = p.sortedBy { it.first })
    // Sans point, l'enveloppe est plate (volume plein, panoramique au centre) : deux points de départ.
    fun started(e: SampleEdit) = points(e).ifEmpty { if (pan) listOf(0 to 45, ENV_WIDTH to 45) else listOf(0 to 0, ENV_WIDTH to 0) }
    Canvas(
        Modifier.fillMaxWidth().height(120.dp)
            .pointerInput(pan) {
                fun toPoint(p: Offset) = (p.x / size.width * ENV_WIDTH).roundToInt().coerceIn(0, ENV_WIDTH) to
                    (p.y / size.height * maxValue).roundToInt().coerceIn(0, maxValue)
                fun nearest(e: SampleEdit, p: Offset): Int {
                    val pts = points(e)
                    val i = pts.indices.minByOrNull { abs(pts[it].first.toFloat() / ENV_WIDTH * size.width - p.x) } ?: return -1
                    return if (abs(pts[i].first.toFloat() / ENV_WIDTH * size.width - p.x) < 28.dp.toPx()) i else -1
                }
                detectTapGestures(
                    onTap = { p -> change(withPoints(current, started(current) + toPoint(p))) },
                    onLongPress = { p ->
                        val e = current
                        val i = nearest(e, p)
                        if (i >= 0) change(withPoints(e, points(e).filterIndexed { k, _ -> k != i }))
                    },
                )
            }
            .pointerInput(pan, "drag") {
                fun toPoint(p: Offset) = (p.x / size.width * ENV_WIDTH).roundToInt().coerceIn(0, ENV_WIDTH) to
                    (p.y / size.height * maxValue).roundToInt().coerceIn(0, maxValue)
                // Points du geste en cours : [current] ne suit qu'à l'image d'après, et une souris envoie plusieurs
                // mouvements par image. Relu entre deux, il faisait attraper le voisin que l'on dépassait.
                var held = emptyList<Pair<Int, Int>>()
                detectDragGestures(
                    onDragStart = { p ->
                        val e = current
                        held = started(e)
                        if (points(e).isEmpty()) change(withPoints(e, held))
                        dragging = held.indices.minByOrNull { abs(held[it].first.toFloat() / ENV_WIDTH * size.width - p.x) } ?: -1
                    },
                    onDragEnd = { dragging = -1 },
                    onDragCancel = { dragging = -1 },
                ) { c, _ ->
                    if (dragging in held.indices) {
                        val moved = toPoint(c.position)
                        held = held.toMutableList().also { it[dragging] = moved }.sortedBy { it.first }
                        dragging = held.indexOf(moved)
                        change(withPoints(current, held))
                    }
                }
            },
    ) {
        drawRect(H2Colors.darker)
        drawWave(o, H2Colors.light.copy(alpha = 0.8f))
        val pts = started(edit)
        val color = if (pan) H2Colors.green else H2Colors.highlight
        if (pan) drawLine(H2Colors.textDim, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), strokeWidth = 1f)
        fun pos(p: Pair<Int, Int>) = Offset(p.first.toFloat() / ENV_WIDTH * size.width, p.second.toFloat() / maxValue * size.height)
        for (k in 1 until pts.size) drawLine(color, pos(pts[k - 1]), pos(pts[k]), strokeWidth = 2.5f)
        for (p in pts) drawCircle(color, radius = 6f, center = pos(p))
    }
}
