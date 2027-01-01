package org.hydrogenoid.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import org.hydrogenoid.core.model.Pattern
import org.hydrogenoid.core.model.Song
import org.hydrogenoid.core.app.AppState
import org.hydrogenoid.core.app.OnlineItemKind
import org.hydrogenoid.core.app.OnlineKit
import org.hydrogenoid.core.app.OnlineKitIndex
import org.hydrogenoid.core.app.OnlineLibrary
import org.hydrogenoid.core.app.OnlineLibraryItem
import org.hydrogenoid.ui.App
import org.hydrogenoid.ui.H2Colors
import org.hydrogenoid.ui.HydrogenoidTheme
import org.hydrogenoid.ui.OnlineKitsDialog
import org.hydrogenoid.ui.OnlineLibraryDialog
import org.hydrogenoid.ui.SampleEditorDialog
import org.hydrogenoid.ui.SongEditor
import org.hydrogenoid.ui.TextInputDialog
import org.hydrogenoid.ui.formatBars
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Fenêtres de l'appli, dessinées hors écran et manipulées à la souris et au clavier. */
@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
internal class DialogsTest : ControllerFixture() {

    private fun ImageComposeScene.pixels(): PixelMap = render(System.nanoTime()).toComposeImageBitmap().toPixelMap()

    /** Trait vertical de couleur [color] : son abscisse et la hauteur qu'il occupe, ou null. */
    private fun PixelMap.verticalLine(color: Color, minHeight: Int = 30): Pair<Int, IntRange>? =
        (0 until width).mapNotNull { x ->
            val ys = (0 until height).filter { y -> this[x, y].let { abs(it.red - color.red) + abs(it.green - color.green) + abs(it.blue - color.blue) < 0.1f } }
            if (ys.size >= minHeight) Triple(x, ys.first()..ys.last(), ys.size) else null
        }.maxByOrNull { it.third }?.let { it.first to it.second }

    private fun ImageComposeScene.drag(from: Offset, to: Offset) {
        sendPointerEvent(PointerEventType.Press, from)
        for (k in 1..10) {
            sendPointerEvent(PointerEventType.Move, Offset(from.x + (to.x - from.x) * k / 10, from.y + (to.y - from.y) * k / 10))
            render(System.nanoTime())
        }
        sendPointerEvent(PointerEventType.Release, to)
        render(System.nanoTime())
    }

    @Test
    fun aMessageStaysOnScreenAboveTheNavigationBar() {
        val c = newController()
        ImageComposeScene(393, 851, Density(1f)) { App(c) }.use { scene ->
            var time = 0L
            fun halfASecondLater(): PixelMap {
                repeat(10) {
                    time += 50_000_000
                    scene.render(time)
                }
                return scene.render(time).toComposeImageBitmap().toPixelMap()
            }
            val before = halfASecondLater()
            onMain { c.deletePattern() }   // « Il faut garder au moins un pattern. »
            repeat(3) {
                val now = halfASecondLater()
                val changed = (0 until 851).filter { y -> (0 until 393).any { x -> now[x, y] != before[x, y] } }
                assertTrue(changed.size > 30, "message effacé : ${changed.size} lignes changées")
                assertTrue(changed.last() < 851 - 64, "barre de navigation couverte : ligne ${changed.last()}")
            }
        }
    }

    @Test
    fun theThreeMarkersOfTheSampleEditorCanBeMoved() {
        val c = newController()
        ImageComposeScene(900, 900, Density(1f)) {
            val state by c.state.collectAsState()
            HydrogenoidTheme { SampleEditorDialog(c, state, 0, 0, 0) {} }
        }.use { scene ->
            var end: Pair<Int, IntRange>? = null
            waitFor("forme d'onde affichée") { scene.pixels().verticalLine(H2Colors.red)?.also { end = it } != null }
            val (right, rows) = end!!
            val left = assertNotNull(scene.pixels().verticalLine(H2Colors.green, minHeight = 20)).first
            val width = right - left
            // Au départ, début et boucle sont tous les deux au début du son.
            scene.drag(Offset(left + 3f, rows.first + 15f), Offset(left + width * 0.3f, rows.first + 15f))
            val start = assertNotNull(scene.pixels().verticalLine(H2Colors.green, minHeight = 20)).first
            assertEquals(0.3f, (start - left) / width.toFloat(), 0.02f, "début")
            scene.drag(Offset(start.toFloat(), rows.last - 15f), Offset(left + width * 0.6f, rows.last - 15f))
            val loop = assertNotNull(scene.pixels().verticalLine(H2Colors.highlight)).first
            assertEquals(0.6f, (loop - left) / width.toFloat(), 0.02f, "boucle")
            assertEquals(start, scene.pixels().verticalLine(H2Colors.green)?.first, "le début n'a pas bougé")
            scene.drag(Offset(right - 3f, rows.first + 15f), Offset(left + width * 0.8f, rows.first + 15f))
            assertEquals(0.8f, (scene.pixels().verticalLine(H2Colors.red)!!.first - left) / width.toFloat(), 0.02f, "fin")
        }
    }

    /**
     * Un point d'enveloppe glissé vite par-dessus son voisin : la souris d'un PC envoie plusieurs
     * mouvements par image, c'est toujours le même point qui doit suivre.
     */
    @Test
    fun anEnvelopePointCanBeDraggedOverItsNeighbour() {
        val c = newController()
        ImageComposeScene(900, 1000, Density(1f)) {
            val state by c.state.collectAsState()
            HydrogenoidTheme { SampleEditorDialog(c, state, 0, 0, 0) {} }
        }.use { scene ->
            var found: Triple<Int, Int, Int>? = null
            // Le trait de l'enveloppe, plat au départ : tout en haut de son dessin, d'un bord à l'autre.
            fun flatLine(map: PixelMap): Triple<Int, Int, Int>? = (400 until map.height).firstNotNullOfOrNull { y ->
                val xs = (0 until map.width).filter { x -> map[x, y] == H2Colors.highlight }
                if (xs.size > 250) Triple(y, xs.first(), xs.last()) else null
            }
            waitFor("enveloppe affichée") { flatLine(scene.pixels())?.also { found = it } != null }
            val (top, left, right) = found!!
            val width = right - left
            fun at(x: Float, y: Float) = Offset(left + width * x, top + 120 * y)
            fun tap(p: Offset) {
                scene.sendPointerEvent(PointerEventType.Press, p)
                scene.sendPointerEvent(PointerEventType.Release, p)
                repeat(40) { scene.render(System.nanoTime()); Thread.sleep(10) }
            }
            tap(at(0.3f, 0.5f))
            tap(at(0.6f, 0.8f))
            scene.sendPointerEvent(PointerEventType.Press, at(0.3f, 0.5f))
            scene.render(System.nanoTime())
            for (x in listOf(0.35f, 0.45f, 0.55f)) {
                scene.sendPointerEvent(PointerEventType.Move, at(x, 0.5f))
                scene.render(System.nanoTime())
            }
            // Le voisin est dépassé au milieu d'une même image.
            for (x in listOf(0.58f, 0.62f, 0.66f, 0.7f, 0.75f)) scene.sendPointerEvent(PointerEventType.Move, at(x, 0.5f))
            scene.render(System.nanoTime())
            scene.sendPointerEvent(PointerEventType.Move, at(0.8f, 0.5f))
            scene.render(System.nanoTime())
            scene.sendPointerEvent(PointerEventType.Release, at(0.8f, 0.5f))
            repeat(20) { scene.render(System.nanoTime()); Thread.sleep(10) }
            // « Appliquer et écouter » : le grand bouton allumé, sous l'enveloppe.
            val map = scene.pixels()
            val button = (top + 130 until map.height).firstNotNullOf { y ->
                val xs = (0 until map.width).filter { x -> map[x, y] == H2Colors.highlight }
                if (xs.size in 100..400) Offset((xs.first() + xs.last()) / 2f, y + 15f) else null
            }
            tap(button)
            waitFor("réglages appliqués") { c.song.instruments[0].components[0].layers[0].sampleEdit != null }
            val points = c.song.instruments[0].components[0].layers[0].sampleEdit!!.volumeEnvelope
            assertEquals(4, points.size, "points : $points")
            assertEquals(0.6f, points[1].first / 841f, 0.02f, "le voisin n'a pas bougé : $points")
            assertEquals(0.8f, points[1].second / 91f, 0.03f, "ni changé de hauteur : $points")
            assertEquals(0.8f, points[2].first / 841f, 0.02f, "le point glissé : $points")
        }
    }

    @Test
    fun aSpaceTypedInATextFieldStaysThere() {
        var confirmed: String? = null
        ImageComposeScene(600, 400, Density(1f)) {
            HydrogenoidTheme { TextInputDialog("Renommer", "Kick", {}, { confirmed = it }) }
        }.use { scene ->
            repeat(3) { scene.render(System.nanoTime()) }
            val field = Offset(300f, 200f)
            scene.sendPointerEvent(PointerEventType.Press, field)
            scene.sendPointerEvent(PointerEventType.Release, field)
            repeat(3) { scene.render(System.nanoTime()) }
            // Un appui non traité ici arrive au raccourci de la fenêtre, qui lance la lecture.
            assertTrue(scene.sendKeyEvent(KeyEvent(Key.Spacebar, KeyEventType.KeyDown)), "la barre d'espace sort du champ")
        }
        assertEquals(null, confirmed)
    }

    @Test
    fun twoOnlineEntriesCanShareOneAddress() {
        val c = newController()
        val url = "https://example.org/kit.h2drumkit"
        val kits = OnlineKitIndex(listOf(OnlineKit("A", url), OnlineKit("B", url)), source = url)
        val patterns = listOf("A", "B").map { OnlineLibraryItem(OnlineItemKind.PATTERN, it, url) }
        val state = AppState(onlineKits = kits, onlineLibrary = OnlineLibrary(patterns, emptyList(), source = url))
        for (dialog in listOf<@Composable () -> Unit>({ OnlineKitsDialog(c, state) {} }, { OnlineLibraryDialog(c, state) {} })) {
            ImageComposeScene(900, 900, Density(1f)) { HydrogenoidTheme { dialog() } }.use { scene ->
                repeat(3) { scene.render(System.nanoTime()) }
            }
        }
    }

    @Test
    fun oneBarIsSingular() {
        assertEquals(listOf("0 mesure", "1 mesure", "2 mesures"), listOf(0, 1, 2).map(::formatBars))
    }

    @Test
    fun aVeryLongSongIsDisplayed() {
        val c = newController()
        // Le pattern B n'est joué que dans les dernières colonnes.
        val song = Song(patterns = listOf(Pattern(name = "A"), Pattern(name = "B")), sequence = List(6000) { listOf(if (it < 5900) 0 else 1) })
        ImageComposeScene(2400, 1000, Density(3f)) {
            HydrogenoidTheme { SongEditor(c, AppState(song = song)) }
        }.use { scene ->
            /** Part du dessin occupée par les cases du pattern [p]. */
            fun shown(p: Int): Float = scene.pixels().let { map ->
                val color = H2Colors.patternPalette[p]
                (400 until map.width).count { x -> (0 until map.height step 8).count { y -> map[x, y] == color } > 3 } / (map.width - 400f)
            }
            assertTrue(shown(0) > 0.6f && shown(1) < 0.1f, "début de la chanson : ${shown(0)}, ${shown(1)}")
            val middle = Offset(1200f, 500f)
            for (k in 1..80) {
                scene.sendPointerEvent(PointerEventType.Scroll, middle, scrollDelta = Offset(500f, 0f))
                scene.render(System.nanoTime() + k * 500_000_000L)
            }
            // Huit colonnes vides suivent la dernière.
            assertTrue(shown(1) > 0.4f && shown(0) < 0.1f, "fin de la chanson : ${shown(0)}, ${shown(1)}")
        }
    }
}
