package org.hydrogenoid.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.runtime.SideEffect
import androidx.compose.material3.SliderState
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.roundToInt
import kotlin.math.sin

/** Bouton carré à libellé, allumé (couleur d'accent) quand [active]. */
@Composable
fun ToggleButton(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    activeColor: Color = H2Colors.highlight,
    minWidth: Dp = 36.dp,
    height: Dp = 34.dp,
) {
    Box(
        modifier
            .widthIn(min = minWidth)
            .height(height)
            .clip(RoundedCornerShape(5.dp))
            .background(if (active) activeColor else H2Colors.base)
            .border(1.dp, H2Colors.darker, RoundedCornerShape(5.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
            color = if (active) Color.Black else H2Colors.text,
        )
    }
}

/** Bouton icône compact, éventuellement allumé. */
@Composable
fun IconButton2(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    activeColor: Color = H2Colors.highlight,
    tint: Color = H2Colors.text,
    size: Dp = 40.dp,
    enabled: Boolean = true,
) {
    Box(
        modifier
            .size(size)
            .clip(RoundedCornerShape(6.dp))
            .background(if (active) activeColor else H2Colors.base)
            .border(1.dp, H2Colors.darker, RoundedCornerShape(6.dp))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon, contentDescription = description, modifier = Modifier.size(size * 0.55f),
            tint = when {
                !enabled -> H2Colors.light
                active -> Color.Black
                else -> tint
            },
        )
    }
}

/**
 * Potentiomètre rotatif : glisser verticalement pour changer la valeur,
 * double-tap pour revenir à [default].
 */
@Composable
fun Knob(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    range: ClosedFloatingPointRange<Float> = 0f..1f,
    default: Float = range.start,
    label: String? = null,
    valueText: (Float) -> String = { ((it - range.start) / (range.endInclusive - range.start) * 100).roundToInt().toString() },
    size: Dp = 38.dp,
    bipolar: Boolean = false,
    color: Color = H2Colors.highlight,
) {
    val current by rememberUpdatedState(value)
    val onChange by rememberUpdatedState(onValueChange)
    var dragValue by remember { mutableFloatStateOf(value) }
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        if (label != null) Text(label, fontSize = 10.sp, color = H2Colors.textDim, maxLines = 1)
        Canvas(
            Modifier
                .size(size)
                .pointerInput(range) {
                    detectTapGestures(onDoubleTap = { onChange(default) })
                }
                .pointerInput(range) {
                    detectDragGestures(
                        onDragStart = { dragValue = current },
                        onDrag = { change, amount ->
                            change.consume()
                            val span = range.endInclusive - range.start
                            dragValue = (dragValue - amount.y / 200f * span + amount.x / 400f * span)
                                .coerceIn(range.start, range.endInclusive)
                            onChange(dragValue)
                        },
                    )
                },
        ) {
            val norm = ((value - range.start) / (range.endInclusive - range.start)).coerceIn(0f, 1f)
            val stroke = 4.dp.toPx()
            val inset = stroke
            val arcSize = Size(this.size.width - 2 * inset, this.size.height - 2 * inset)
            drawArc(H2Colors.darker, 135f, 270f, false, Offset(inset, inset), arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
            if (bipolar) {
                val start = 270f
                val sweep = (norm - 0.5f) * 270f
                drawArc(color, start, sweep, false, Offset(inset, inset), arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
            } else {
                drawArc(color, 135f, norm * 270f, false, Offset(inset, inset), arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
            }
            val angle = (135f + norm * 270f) * PI.toFloat() / 180f
            val r = this.size.minDimension / 2 - inset * 2
            val c = center
            drawLine(H2Colors.text, c, Offset(c.x + cos(angle) * r, c.y + sin(angle) * r), strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
        }
        Text(valueText(value), fontSize = 10.sp, color = H2Colors.text, maxLines = 1)
    }
}

/** Fader vertical (volume) : glisser, double-tap = 0 dB. */
@Composable
fun VerticalFader(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    max: Float = 1.5f,
    default: Float = 1f,
) {
    val onChange by rememberUpdatedState(onValueChange)
    Canvas(
        modifier
            .width(30.dp)
            .pointerInput(max) { detectTapGestures(onDoubleTap = { onChange(default) }) }
            .pointerInput(max) {
                detectDragGestures(
                    onDragStart = { pos -> onChange(((1f - pos.y / size.height) * max).coerceIn(0f, max)) },
                    onDrag = { change, _ ->
                        change.consume()
                        onChange(((1f - change.position.y / size.height) * max).coerceIn(0f, max))
                    },
                )
            },
    ) {
        val trackW = 6.dp.toPx()
        val x = size.width / 2
        drawRoundRect(H2Colors.darker, Offset(x - trackW / 2, 0f), Size(trackW, size.height), androidx.compose.ui.geometry.CornerRadius(3f))
        val unityY = size.height * (1f - 1f / max)
        drawLine(H2Colors.light, Offset(x - 12.dp.toPx(), unityY), Offset(x + 12.dp.toPx(), unityY), 1.dp.toPx())
        val y = size.height * (1f - (value / max).coerceIn(0f, 1f))
        val capH = 14.dp.toPx()
        drawRoundRect(H2Colors.light, Offset(0f, y - capH / 2), Size(size.width, capH), androidx.compose.ui.geometry.CornerRadius(4f))
        drawLine(Color.Black, Offset(2f, y), Offset(size.width - 2f, y), 2.dp.toPx())
    }
}

/** Vu-mètre crête (échelle en dB, -60 … +3). */
@Composable
fun LevelMeter(peakL: Float, peakR: Float, modifier: Modifier = Modifier) {
    Canvas(modifier.width(14.dp)) {
        fun level(p: Float): Float {
            if (p <= 0.000001f) return 0f
            val db = 20f * log10(p)
            return ((db + 60f) / 63f).coerceIn(0f, 1f)
        }
        val w = size.width / 2 - 1
        listOf(peakL, peakR).forEachIndexed { i, p ->
            val x = i * (w + 2)
            drawRect(H2Colors.darker, Offset(x, 0f), Size(w, size.height))
            val l = level(p)
            val h = size.height * l
            val color = when {
                p >= 0.99f -> H2Colors.red
                p >= 0.5f -> H2Colors.highlight
                else -> H2Colors.green
            }
            drawRect(color, Offset(x, size.height - h), Size(w, h))
        }
    }
}

/** Curseur horizontal avec libellé et valeur. */
@Composable
fun LabeledSlider(
    label: String,
    value: Float,
    onValueChange: (Float) -> Unit,
    range: ClosedFloatingPointRange<Float>,
    valueText: (Float) -> String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, fontSize = 13.sp, color = H2Colors.textDim)
            Text(valueText(value), fontSize = 13.sp, color = H2Colors.text)
        }
        val clamped = value.coerceIn(range.start, range.endInclusive)
        val state = remember(range) { SliderState(clamped, 0, range) }   // valeur, pas (continu), plage
        // Valeur changée ailleurs (annulation, autre instrument…) : recopiée dans le curseur.
        SideEffect { if (state.value != clamped) state.value = clamped }
        Slider(
            state = state,
            onValueChange = { v ->
                state.value = v
                onValueChange(v)
            },
            enabled = enabled,
            modifier = Modifier.height(32.dp),
            colors = SliderDefaults.colors(
                thumbColor = H2Colors.highlight, activeTrackColor = H2Colors.highlight, inactiveTrackColor = H2Colors.darker,
            ),
        )
    }
}

@Composable
fun LabeledSwitch(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), fontSize = 14.sp)
        Switch(
            checked = checked, onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedTrackColor = H2Colors.highlight, checkedThumbColor = Color.Black,
                uncheckedTrackColor = H2Colors.darker, uncheckedThumbColor = H2Colors.textDim, uncheckedBorderColor = H2Colors.light,
            ),
        )
    }
}

/** Sélecteur déroulant compact. */
@Composable
fun <T> Dropdown(
    selected: T,
    options: List<T>,
    label: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    minWidth: Dp = 64.dp,
) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        Box(
            Modifier
                .widthIn(min = minWidth)
                .height(34.dp)
                .clip(RoundedCornerShape(5.dp))
                .background(H2Colors.spinBox)
                .border(1.dp, H2Colors.darker, RoundedCornerShape(5.dp))
                .clickable { open = true }
                .padding(horizontal = 8.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            // Flèche hors du texte : toujours visible, même quand un nom long est tronqué
            // (pas de weight : le menu est parfois dans une rangée de largeur non bornée).
            Box(contentAlignment = Alignment.CenterStart) {
                Text(label(selected), Modifier.padding(end = 18.dp), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("▾", Modifier.align(Alignment.CenterEnd), fontSize = 13.sp, maxLines = 1)
            }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for (o in options) {
                DropdownMenuItem(text = { Text(label(o)) }, onClick = {
                    open = false
                    onSelect(o)
                })
            }
        }
    }
}

/** Champ numérique à boutons −/+ (tempo, signature…). */
@Composable
fun Stepper(
    value: String,
    onMinus: () -> Unit,
    onPlus: () -> Unit,
    modifier: Modifier = Modifier,
    onValueClick: (() -> Unit)? = null,
    width: Dp = 56.dp,
) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        IconButton2(H2Icons.Minus, "moins", onMinus, size = 30.dp)
        Box(
            Modifier.width(width).height(30.dp).padding(horizontal = 2.dp).clip(RoundedCornerShape(4.dp))
                .background(H2Colors.spinBox)
                .let { if (onValueClick != null) it.clickable(onClick = onValueClick) else it },
            contentAlignment = Alignment.Center,
        ) {
            Text(value, fontSize = 14.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, maxLines = 1)
        }
        IconButton2(H2Icons.Plus, "plus", onPlus, size = 30.dp)
    }
}

fun formatDb(gain: Float): String {
    if (gain <= 0.0001f) return "-∞"
    val db = 20f * log10(gain)
    return (if (db >= 0) "+" else "") + ((db * 10).roundToInt() / 10f).toString()
}

fun formatPan(pan: Float): String {
    val p = (pan * 100).roundToInt()
    return when {
        p == 0 -> "C"
        p < 0 -> "G${-p}"
        else -> "D$p"
    }
}

fun formatPercent(v: Float): String = "${(v * 100).roundToInt()} %"

/** « 1 mesure », « 8 mesures ». */
fun formatBars(count: Int): String = if (count > 1) "$count mesures" else "$count mesure"

/**
 * Champ de texte : la barre d'espace y écrit une espace. Le champ laisse passer l'appui (il attend le
 * caractère) ; sans ceci il arrive au raccourci de la fenêtre, qui lance ou arrête la lecture.
 */
internal fun Modifier.keepSpacebar(): Modifier = onKeyEvent { it.key == Key.Spacebar && !it.isCtrlPressed }

/**
 * Dessin plus grand que l'écran, à mettre dans un conteneur qui défile. `Modifier.size` ferme l'appli
 * dès que la taille dépasse ce que Compose sait représenter dans ses contraintes : quelques centaines
 * de mesures et de patterns suffisent sur un téléphone. Ici, la taille est annoncée sans passer par elles.
 */
@Composable
internal fun LargeCanvas(width: Dp, height: Dp, modifier: Modifier = Modifier, onDraw: DrawScope.() -> Unit) = Spacer(
    modifier.drawBehind(onDraw).layout { measurable, _ ->
        val content = measurable.measure(Constraints())
        layout(width.roundToPx().coerceAtMost(MAX_LAYOUT_PX), height.roundToPx().coerceAtMost(MAX_LAYOUT_PX)) { content.place(0, 0) }
    },
)

/** Limite de Compose pour la taille d'un élément : 2^24 pixels. */
private const val MAX_LAYOUT_PX = 16_000_000
