package org.hydrogenoid.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.hydrogenoid.core.app.AppController
import org.hydrogenoid.core.app.BusyKind

enum class Screen(val label: String, val icon: ImageVector) {
    PATTERN("Pattern", H2Icons.Grid),
    SONG("Chanson", H2Icons.Song),
    PADS("Pads", H2Icons.Pads),
    MIXER("Mixeur", H2Icons.Mixer),
    KIT("Kit", H2Icons.Kit),
}

enum class AppDialog { OPEN_SONG, EXPORT_AUDIO, SONG_INFO, MIDI, PAD_MAP, JOURNAL, ONLINE_KITS, ONLINE_LIBRARY, PREFERENCES, ABOUT }

/**
 * À appeler avant de remplacer la chanson (nouvelle, ouverture…) : si elle a des
 * modifications non enregistrées, l'action attend la réponse de l'utilisateur.
 */
val LocalReplaceGuard = staticCompositionLocalOf<(() -> Unit) -> Unit> { { it() } }

/** Interface complète de Hydrogenoid (Android et PC). */
@Composable
fun App(controller: AppController, initialScreen: Screen = Screen.PATTERN, initialDialog: AppDialog? = null) {
    HydrogenoidTheme {
        val state by controller.state.collectAsState()
        var screen by remember { mutableStateOf(initialScreen) }
        var dialog by remember { mutableStateOf(initialDialog) }
        val snackbar = remember { SnackbarHostState() }
        var pendingReplace by remember { mutableStateOf<(() -> Unit)?>(null) }
        val replaceGuard: (() -> Unit) -> Unit = remember(controller) {
            { action -> if (controller.state.value.modified) pendingReplace = action else action() }
        }

        LaunchedEffect(state.message) {
            val m = state.message ?: return@LaunchedEffect
            controller.consumeMessage()
            snackbar.showSnackbar(m)
        }
        LaunchedEffect(screen) { controller.setMetersEnabled(screen == Screen.MIXER) }

        CompositionLocalProvider(LocalReplaceGuard provides replaceGuard) {
        Scaffold(
            snackbarHost = { SnackbarHost(snackbar) },
            containerColor = H2Colors.window,
        ) { padding ->
            BoxWithConstraints(Modifier.fillMaxSize().padding(padding)) {
                val wide = maxWidth >= 840.dp
                val landscape = maxWidth > maxHeight
                val compact = maxWidth < 600.dp
                val tall = maxHeight >= 560.dp
                val narrow = maxWidth < 380.dp
                Column(Modifier.fillMaxSize()) {
                    TransportBar(controller, state, compact = compact, onDialog = { dialog = it }, narrow = narrow)
                    HorizontalDivider(color = H2Colors.darker)
                    Row(Modifier.weight(1f).fillMaxWidth()) {
                        if (!compact || landscape) {
                            NavigationRail(containerColor = H2Colors.darker, modifier = Modifier.width(76.dp)) {
                                for (s in Screen.entries) {
                                    NavigationRailItem(
                                        selected = screen == s,
                                        onClick = { screen = s },
                                        icon = { Icon(s.icon, s.label, Modifier.size(22.dp)) },
                                        label = { Text(s.label, fontSize = 11.sp) },
                                        colors = NavigationRailItemDefaults.colors(
                                            selectedIconColor = Color.Black, indicatorColor = H2Colors.highlight,
                                            unselectedIconColor = H2Colors.textDim, unselectedTextColor = H2Colors.textDim,
                                            selectedTextColor = H2Colors.highlight,
                                        ),
                                    )
                                }
                            }
                        }
                        Box(Modifier.weight(1f).fillMaxSize()) {
                            when (screen) {
                                Screen.PATTERN -> if (wide && !compact && tall) {
                                    // Disposition d'Hydrogen : chanson en haut, pattern en dessous.
                                    Column(Modifier.fillMaxSize()) {
                                        SongEditor(controller, state, Modifier.weight(0.38f).fillMaxWidth())
                                        HorizontalDivider(color = H2Colors.darker, thickness = 3.dp)
                                        PatternEditor(controller, state, Modifier.weight(0.62f).fillMaxWidth())
                                    }
                                } else {
                                    PatternEditor(controller, state, Modifier.fillMaxSize())
                                }
                                Screen.SONG -> SongEditor(controller, state, Modifier.fillMaxSize())
                                Screen.PADS -> PadsScreen(controller, state, Modifier.fillMaxSize(), onDialog = { dialog = it })
                                Screen.MIXER -> MixerScreen(controller, state, Modifier.fillMaxSize())
                                Screen.KIT -> KitScreen(controller, state, Modifier.fillMaxSize(), onDialog = { dialog = it })
                            }
                        }
                    }
                    if (compact && !landscape) {
                        NavigationBar(containerColor = H2Colors.darker, modifier = Modifier.height(64.dp)) {
                            for (s in Screen.entries) {
                                NavigationBarItem(
                                    selected = screen == s,
                                    onClick = { screen = s },
                                    icon = { Icon(s.icon, s.label, Modifier.size(20.dp)) },
                                    label = { Text(s.label, fontSize = 10.sp) },
                                    colors = NavigationBarItemDefaults.colors(
                                        selectedIconColor = Color.Black, indicatorColor = H2Colors.highlight,
                                        unselectedIconColor = H2Colors.textDim, unselectedTextColor = H2Colors.textDim,
                                        selectedTextColor = H2Colors.highlight,
                                    ),
                                )
                            }
                        }
                    }
                }
            }
        }

        when (dialog) {
            AppDialog.OPEN_SONG -> OpenSongDialog(controller) { dialog = null }
            AppDialog.EXPORT_AUDIO -> ExportAudioDialog(controller, state) { dialog = null }
            AppDialog.SONG_INFO -> SongInfoDialog(controller, state) { dialog = null }
            AppDialog.MIDI -> MidiDialog(controller, state, onDialog = { dialog = it }) { dialog = null }
            AppDialog.PAD_MAP -> PadMapDialog(controller, state) { dialog = null }
            AppDialog.JOURNAL -> JournalDialog(controller, state) { dialog = null }
            AppDialog.ONLINE_KITS -> OnlineKitsDialog(controller, state) { dialog = null }
            AppDialog.ONLINE_LIBRARY -> OnlineLibraryDialog(controller, state) { dialog = null }
            AppDialog.PREFERENCES -> PreferencesDialog(controller, state) { dialog = null }
            AppDialog.ABOUT -> AboutDialog(controller) { dialog = null }
            null -> {}
        }
        }

        pendingReplace?.let { action ->
            AlertDialog(
                onDismissRequest = { pendingReplace = null },
                title = { Text("Modifications non enregistrées") },
                text = { Text("« ${state.song.name} » a des modifications non enregistrées. Les enregistrer avant de continuer ?") },
                confirmButton = {
                    TextButton(onClick = {
                        pendingReplace = null
                        controller.saveSong(onSaved = action)   // rien n'est remplacé si l'enregistrement échoue
                    }) { Text("Enregistrer") }
                },
                dismissButton = {
                    Row {
                        TextButton(onClick = { pendingReplace = null }) { Text("Annuler") }
                        TextButton(onClick = {
                            pendingReplace = null
                            action()
                        }) { Text("Ne pas enregistrer", color = H2Colors.red) }
                    }
                },
            )
        }

        val busy = state.busy
        if (busy != null) {
            AlertDialog(
                onDismissRequest = {},
                confirmButton = {
                    if (state.progress != null && (state.busyKind == BusyKind.EXPORT || state.busyKind == BusyKind.DOWNLOAD)) {
                        TextButton(onClick = { controller.cancelBusy() }) { Text("Annuler") }
                    }
                },
                title = { Text(busy) },
                text = {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        val p = state.progress
                        if (p != null) {
                            LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth(), color = H2Colors.highlight)
                            Text("${(p * 100).toInt()} %")
                        } else {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = H2Colors.highlight)
                        }
                    }
                },
            )
        }
    }
}

/** Message discret affiché quand un écran n'a rien à montrer. */
@Composable
fun EmptyHint(text: String, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize().background(H2Colors.window), contentAlignment = Alignment.Center) {
        Text(text, color = H2Colors.textDim, modifier = Modifier.padding(24.dp))
    }
}
