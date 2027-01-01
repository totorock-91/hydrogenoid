package org.hydrogenoid.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.hydrogenoid.core.app.AppController
import org.hydrogenoid.core.app.AppState
import org.hydrogenoid.core.model.PatternModeKind
import org.hydrogenoid.core.model.PlaybackMode

private val CELL_W = 34.dp
private val CELL_H = 32.dp
private val NAME_W = 124.dp
private val RULER_H = 30.dp

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SongEditor(controller: AppController, state: AppState, modifier: Modifier = Modifier) {
    val song = state.song
    val columns = maxOf(song.sequence.size + 8, 16)
    val hScroll = rememberScrollState()
    val vScroll = rememberScrollState()
    var columnMenu by remember { mutableStateOf<Int?>(null) }
    var tempoDialog by remember { mutableStateOf<Int?>(null) }
    var renameIndex by remember { mutableStateOf<Int?>(null) }

    Column(modifier.background(H2Colors.window)) {
        Row(
            Modifier.fillMaxWidth().background(H2Colors.dark).horizontalScroll(rememberScrollState())
                .padding(horizontal = 6.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton2(H2Icons.Plus, "Nouveau pattern", controller::addPattern, size = 34.dp)
            ToggleButton("Timeline", song.isTimelineActivated, { controller.setTimelineActive(!song.isTimelineActivated) })
            ToggleButton(
                "Empilé", song.patternModeKind == PatternModeKind.STACKED,
                {
                    controller.setPatternModeKind(
                        if (song.patternModeKind == PatternModeKind.STACKED) PatternModeKind.SELECTED else PatternModeKind.STACKED,
                    )
                },
            )
            val seconds = songSeconds(state)
            Text(
                "${formatBars(song.sequence.size)} · ${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}",
                fontSize = 12.sp, color = H2Colors.textDim,
            )
            Text("Touchez une case pour placer un pattern ; appui long sur la règle : colonne.", fontSize = 11.sp, color = H2Colors.light)
        }
        Row(Modifier.weight(1f).fillMaxWidth()) {
            // Liste des patterns.
            Column(Modifier.width(NAME_W).fillMaxHeight().background(H2Colors.dark)) {
                Box(Modifier.fillMaxWidth().height(RULER_H).background(H2Colors.darker), contentAlignment = Alignment.CenterStart) {
                    Text("  Patterns", fontSize = 11.sp, color = H2Colors.textDim)
                }
                Column(Modifier.verticalScroll(vScroll)) {
                    song.patterns.forEachIndexed { index, p ->
                        var menu by remember { mutableStateOf(false) }
                        val selected = index == state.selectedPattern
                        val stacked = song.patternModeKind == PatternModeKind.STACKED
                        Box {
                            Row(
                                Modifier.fillMaxWidth().height(CELL_H)
                                    .background(if (selected) H2Colors.songSelectedRow else if (index % 2 == 0) H2Colors.base else H2Colors.dark)
                                    .combinedClickable(
                                        onClick = {
                                            if (stacked && song.mode == PlaybackMode.PATTERN) controller.toggleStacked(index)
                                            controller.selectPattern(index)
                                        },
                                        onLongClick = { menu = true },
                                    )
                                    .padding(horizontal = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(Modifier.size(10.dp).background(H2Colors.patternPalette[index % H2Colors.patternPalette.size]))
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    p.name, Modifier.weight(1f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    color = if (selected) Color.Black else H2Colors.text,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                )
                                if (stacked && index in state.stackedPatterns) Text("●", color = H2Colors.stackedOn, fontSize = 12.sp)
                            }
                            DropdownMenu(menu, { menu = false }) {
                                @Composable
                                fun item(label: String, action: () -> Unit) = DropdownMenuItem(
                                    text = { Text(label) },
                                    onClick = {
                                        menu = false
                                        action()
                                    },
                                )
                                item("Renommer…") { renameIndex = index }
                                item("Dupliquer") { controller.duplicatePattern(index) }
                                item("Supprimer") { controller.deletePattern(index) }
                                if (index > 0) item("Monter") { controller.movePattern(index, index - 1) }
                                if (index < song.patterns.size - 1) item("Descendre") { controller.movePattern(index, index + 1) }
                            }
                        }
                    }
                    Spacer(Modifier.height(24.dp))
                }
            }
            // Règle + grille.
            Box(Modifier.weight(1f).fillMaxHeight().horizontalScroll(hScroll)) {
                Column {
                    SongRuler(controller, state, columns, hScroll, onColumnMenu = { columnMenu = it })
                    Box(Modifier.verticalScroll(vScroll)) {
                        SongGrid(controller, state, columns, hScroll, vScroll)
                    }
                }
            }
        }
    }

    columnMenu?.let { column ->
        ColumnMenuDialog(
            column = column,
            hasMarker = song.tempoMarkers.any { it.column == column },
            onDismiss = { columnMenu = null },
            onLocate = { controller.locateColumn(column) },
            onInsertBefore = { controller.insertColumn(column) },
            onInsertAfter = { controller.insertColumn(column + 1) },
            onDuplicate = { controller.duplicateColumn(column) },
            onDelete = { controller.deleteColumn(column) },
            onTempo = { tempoDialog = column },
            onRemoveTempo = { controller.setTempoMarker(column, null) },
        )
    }
    tempoDialog?.let { column ->
        val current = song.tempoMarkers.firstOrNull { it.column == column }?.bpm ?: song.bpm
        TextInputDialog("Tempo à partir de la colonne ${column + 1} (BPM)", formatBpm(current), onDismiss = { tempoDialog = null }) {
            it.replace(',', '.').toFloatOrNull()?.let { bpm -> controller.setTempoMarker(column, bpm) }
            tempoDialog = null
        }
    }
    renameIndex?.let { index ->
        TextInputDialog("Nom du pattern", song.patterns.getOrNull(index)?.name ?: "", onDismiss = { renameIndex = null }) {
            controller.renamePattern(index, it)
            renameIndex = null
        }
    }
}

private fun songSeconds(state: AppState): Int {
    val song = state.song
    var seconds = 0.0
    for (c in song.sequence.indices) {
        val bpm = if (song.isTimelineActivated) song.tempoMarkers.lastOrNull { it.column <= c }?.bpm ?: song.bpm else song.bpm
        seconds += song.columnLength(c) * 60.0 / (bpm * 48.0)
    }
    return seconds.toInt()
}

/** Cases de [cellPx] pixels visibles dans une zone qui défile, parmi [count] : elles seules sont dessinées. */
private fun ScrollState.visibleCells(cellPx: Float, count: Int): IntRange {
    val first = (value / cellPx).toInt()
    return first.coerceAtLeast(0)..(first + (viewportSize / cellPx).toInt() + 1).coerceAtMost(count - 1)
}

@Composable
private fun SongRuler(controller: AppController, state: AppState, columns: Int, hScroll: ScrollState, onColumnMenu: (Int) -> Unit) {
    val density = LocalDensity.current
    val transport = controller.transport.collectAsState()
    val song = state.song
    val measurer = rememberTextMeasurer(cacheSize = 128)
    val font = LocalTextStyle.current.fontFamily
    LargeCanvas(
        CELL_W * columns, RULER_H,
        Modifier.background(H2Colors.darker).pointerInput(columns) {
            val cellPx = with(density) { CELL_W.toPx() }
            detectTapGestures(
                onTap = { pos -> controller.locateColumn((pos.x / cellPx).toInt()) },
                onLongPress = { pos -> onColumnMenu((pos.x / cellPx).toInt()) },
            )
        },
    ) {
        val cellPx = CELL_W.toPx()
        val t = transport.value
        if (t.mode == PlaybackMode.SONG && t.column >= 0) {
            drawRect(H2Colors.highlight.copy(alpha = 0.5f), Offset(t.column * cellPx, 0f), Size(cellPx, size.height))
        }
        /** Texte centré dans la colonne [c], posé sur [bottom] ; retourne son bord supérieur. */
        fun label(text: String, c: Int, bottom: Float, fontSize: TextUnit, color: Color): Float {
            val layout = measurer.measure(text, TextStyle(fontSize = fontSize, fontFamily = font))
            val top = bottom - layout.size.height
            drawText(layout, color, Offset(c * cellPx + (cellPx - layout.size.width) / 2, top))
            return top
        }
        for (c in hScroll.visibleCells(cellPx, columns)) {
            drawLine(H2Colors.songLine, Offset(c * cellPx, size.height * 0.5f), Offset(c * cellPx, size.height), 1f)
            val top = label("${c + 1}", c, size.height - 2.dp.toPx(), 10.sp, if (c < song.sequence.size) H2Colors.text else H2Colors.light)
            val marker = if (song.isTimelineActivated) song.tempoMarkers.firstOrNull { it.column == c } else null
            if (marker != null) {
                drawRect(H2Colors.red, Offset(c * cellPx + 2, 2f), Size(cellPx - 4, 6f))
                label(formatBpm(marker.bpm), c, top + 2.dp.toPx(), 8.sp, H2Colors.red)
            }
        }
    }
}

@Composable
private fun SongGrid(controller: AppController, state: AppState, columns: Int, hScroll: ScrollState, vScroll: ScrollState) {
    val density = LocalDensity.current
    val transport = controller.transport.collectAsState()
    val currentState by rememberUpdatedState(state)
    val song = state.song
    val rows = song.patterns.size
    LargeCanvas(
        CELL_W * columns, CELL_H * rows.coerceAtLeast(1) + 24.dp,
        Modifier.pointerInput(columns) {
            val cellPx = with(density) { CELL_W.toPx() }
            val rowPx = with(density) { CELL_H.toPx() }
            detectTapGestures { pos ->
                val c = (pos.x / cellPx).toInt()
                val r = (pos.y / rowPx).toInt()
                if (r in currentState.song.patterns.indices && c >= 0) controller.toggleCell(c, r)
            }
        },
    ) {
        val cellPx = CELL_W.toPx()
        val rowPx = CELL_H.toPx()
        val shownRows = vScroll.visibleCells(rowPx, rows)
        val shownColumns = hScroll.visibleCells(cellPx, columns)
        for (r in shownRows) {
            val bg = when {
                r == state.selectedPattern -> H2Colors.songSelectedRow
                r % 2 == 0 -> H2Colors.songBackground
                else -> H2Colors.songAlternateRow
            }
            drawRect(bg, Offset(0f, r * rowPx), Size(columns * cellPx, rowPx))
        }
        for (c in shownColumns) drawLine(H2Colors.songLine, Offset(c * cellPx, 0f), Offset(c * cellPx, rows * rowPx), 1f)
        for (r in 0..rows) if (r in shownRows || r - 1 in shownRows) drawLine(H2Colors.songLine, Offset(0f, r * rowPx), Offset(columns * cellPx, r * rowPx), 1f)
        val t = transport.value
        for (c in shownColumns) {
            for (p in song.sequence.getOrElse(c) { emptyList() }) {
                if (p !in shownRows) continue
                val playing = t.playing && t.mode == PlaybackMode.SONG && t.column == c
                val color = if (playing) H2Colors.songCellPlaying else H2Colors.patternPalette[p % H2Colors.patternPalette.size]
                drawRoundRect(color, Offset(c * cellPx + 3, p * rowPx + 3), Size(cellPx - 6, rowPx - 6), CornerRadius(4f))
                drawRoundRect(Color.Black.copy(alpha = 0.5f), Offset(c * cellPx + 3, p * rowPx + 3), Size(cellPx - 6, rowPx - 6), CornerRadius(4f), style = Stroke(1f))
            }
        }
        if (t.playing && t.mode == PlaybackMode.SONG && t.column >= 0) {
            val frac = (t.tickInColumn / t.cycleLength.coerceAtLeast(1)).toFloat().coerceIn(0f, 1f)
            val x = (t.column + frac) * cellPx
            drawLine(H2Colors.playhead, Offset(x, 0f), Offset(x, rows * rowPx), 3f)
        }
    }
}
