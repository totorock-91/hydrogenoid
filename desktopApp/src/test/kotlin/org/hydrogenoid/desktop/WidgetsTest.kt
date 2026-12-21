package org.hydrogenoid.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import org.hydrogenoid.ui.HydrogenoidTheme
import org.hydrogenoid.ui.LabeledSlider
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Curseur commun (mixeur, instrument) : un glissé à la souris change la valeur, une valeur venue d'ailleurs le suit. */
class WidgetsTest {
    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun sliderFollowsDragsAndOutsideChanges() {
        var value by mutableStateOf(0.5f)
        val received = mutableListOf<Float>()
        ImageComposeScene(400, 120, Density(1f)) {
            HydrogenoidTheme {
                LabeledSlider("Volume", value, { v -> received += v; value = v }, 0f..1f, { "${(it * 100).toInt()} %" })
            }
        }.use { scene ->
            scene.render(0)
            // Glissé du milieu vers la droite, sur la piste (sous l'étiquette).
            val y = 40f
            scene.sendPointerEvent(PointerEventType.Press, Offset(200f, y))
            scene.render(16_000_000)
            for (x in listOf(260f, 320f, 380f, 395f)) {
                scene.sendPointerEvent(PointerEventType.Move, Offset(x, y))
                scene.render(32_000_000)
            }
            scene.sendPointerEvent(PointerEventType.Release, Offset(395f, y))
            scene.render(48_000_000)
            assertTrue(received.isNotEmpty(), "le curseur a appelé onValueChange")
            assertTrue(value > 0.9f, "valeur après glissé vers la droite : $value")
            // Valeur changée par le programme (annulation…) : le curseur la reprend, sans rappel.
            received.clear()
            value = 0.25f
            scene.render(64_000_000)
            assertEquals(0, received.size)
        }
    }
}
