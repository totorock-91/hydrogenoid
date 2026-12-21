package org.hydrogenoid.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.hydrogenoid.core.app.AppController
import org.hydrogenoid.core.app.AppState
import org.hydrogenoid.core.engine.AudioInfo
import org.hydrogenoid.core.engine.Interpolation
import kotlin.math.roundToInt

/** Réglages de l'appli qui ne dépendent pas de la chanson (enregistrement, audio…). */
@Composable
fun PreferencesDialog(controller: AppController, state: AppState, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Préférences") },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Fermer") } },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Enregistrement en direct", fontWeight = FontWeight.Bold)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Décompte avant la prise", Modifier.weight(1f))
                    Dropdown(
                        state.countInBars, listOf(0, 1, 2),
                        { when (it) { 0 -> "aucun"; 1 -> "1 mesure"; else -> "$it mesures" } },
                        controller::setCountInBars,
                    )
                }
                LabeledSwitch("Caler la prise sur la grille de l'éditeur", state.recordQuantize, controller::setRecordQuantize)
                Text(
                    "Quand l'enregistrement ● est armé, la lecture démarre après ce décompte (un clic par temps, " +
                        "accent sur le premier), calé exactement sur la mesure. Sans enregistrement, pas de décompte : " +
                        "rien ne s'entend en trop vers l'enregistreur multipiste. Sans calage, les frappes sont " +
                        "gardées au tick près (1/192 de ronde), avec le groove du jeu, comme Hydrogen sans quantification.",
                    fontSize = 12.sp, color = H2Colors.textDim,
                )
                HorizontalDivider()
                AudioOutputSection(controller, state)
                if (controller.platform.isMobile) {
                    HorizontalDivider()
                    Text("Lecture", fontWeight = FontWeight.Bold)
                    LabeledSwitch("Garder l'écran allumé pendant la lecture", state.keepScreenOn, controller::setKeepScreenOn)
                    Text(
                        "La lecture continue écran éteint ou appli en arrière-plan (notification « Hydrogenoid — lecture », " +
                            "bouton Arrêter). Sur Xiaomi (MIUI), réglez la batterie de Hydrogenoid sur « Pas de restrictions » " +
                            "pour qu'elle ne soit jamais coupée pendant une prise.",
                        fontSize = 12.sp, color = H2Colors.textDim,
                    )
                }
            }
        },
    )
}

/** Sortie audio : latence estimée, tampon et (PC) périphérique de sortie. */
@Composable
private fun AudioOutputSection(controller: AppController, state: AppState) {
    val info by controller.audioInfo.collectAsState()
    val xruns by controller.audioXruns.collectAsState()
    val mobile = controller.platform.isMobile
    if (!mobile) LaunchedEffect(Unit) { controller.refreshOutputDevices() }

    Text("Sortie audio", fontWeight = FontWeight.Bold)
    Text(state.audioDescription.ifEmpty { "Sortie audio inactive" }, fontSize = 12.sp, color = H2Colors.textDim)
    val current = info
    Text(
        if (current == null) "Latence : inconnue (sortie fermée)"
        else "Latence de sortie estimée : ${formatMs(current.latencyMs)} (tampon ${current.bufferFrames} trames à ${current.sampleRate} Hz)",
        fontSize = 13.sp,
    )
    if (xruns >= 0) {
        Text(
            "Décrochages depuis le lancement : $xruns",
            fontSize = 13.sp, color = if (xruns > 0) H2Colors.red else H2Colors.text,
        )
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Tampon", Modifier.weight(1f))
        Dropdown(
            state.audioBufferFrames, bufferChoices(mobile, current, state.audioBufferFrames),
            { bufferLabel(it, current, mobile) },
            controller::setAudioBufferFrames,
            minWidth = 120.dp,
        )
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Interpolation", Modifier.weight(1f))
        Dropdown(
            state.interpolation, Interpolation.entries.toList(), { it.label },
            controller::setInterpolation,
            Modifier.widthIn(max = 260.dp),
            minWidth = 120.dp,
        )
    }
    if (!mobile) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Périphérique", Modifier.weight(1f))
            Dropdown(
                state.audioDevice, (listOf("") + state.outputDevices + listOf(state.audioDevice)).distinct(),
                { it.ifEmpty { "celui du système" } },
                controller::setAudioOutputDevice,
                Modifier.widthIn(max = 280.dp),   // noms longs (sorties HDMI des cartes graphiques…) : points de suspension
                minWidth = 120.dp,
            )
        }
    }
    Text(
        "Petit tampon : pads et DR-101 plus réactifs. Si le son craque (les décrochages augmentent), " +
            "choisissez un tampon plus grand. " +
            if (mobile) "Le réglage s'applique tout de suite." else "La sortie est rouverte (court silence).",
        fontSize = 12.sp, color = H2Colors.textDim,
    )
    Text(
        "Interpolation : calcul des notes transposées, et des échantillons à 44,1 kHz joués à 48 kHz " +
            "(cas courant sur téléphone). « Linéaire » donne le même son qu'Hydrogen, dont c'est le réglage " +
            "par défaut ; « Hermite » garde mieux les aigus.",
        fontSize = 12.sp, color = H2Colors.textDim,
    )
}

/** Android : multiples de la rafale matérielle ; PC : périodes usuelles. 0 = automatique. */
private fun bufferChoices(mobile: Boolean, info: AudioInfo?, selected: Int): List<Int> {
    val choices = if (mobile) {
        val burst = info?.framesPerBurst?.takeIf { it > 0 }
        if (burst == null) emptyList()
        else listOf(1, 2, 3, 4, 6, 8).map { burst * it }.filter { info.capacityFrames <= 0 || it <= info.capacityFrames }
    } else {
        listOf(64, 128, 256, 512, 1024, 2048)
    }
    return (listOf(0) + choices + listOf(selected)).distinct().sorted()
}

private fun bufferLabel(frames: Int, info: AudioInfo?, mobile: Boolean): String {
    if (frames <= 0) return if (mobile) "automatique (2 rafales)" else "automatique (256)"
    val rate = info?.sampleRate?.takeIf { it > 0 } ?: return "$frames trames"
    return "$frames trames (${formatMs(1000.0 * frames / rate)})"
}

private fun formatMs(ms: Double): String =
    if (ms < 0) "inconnue" else ((ms * 10).roundToInt() / 10.0).toString().replace('.', ',') + " ms"
