package org.hydrogenoid.core.app

import org.hydrogenoid.core.engine.ExportFormat
import org.hydrogenoid.core.engine.Interpolation
import org.hydrogenoid.core.engine.MidiSettings

/**
 * Réglages de l'appli (hors chanson) ↔ fichier de réglages (clé = valeur). Sans état : la
 * lecture complète un [AppState], l'écriture part de l'état courant et garde les clés inconnues.
 */
object SettingsCodec {

    /** État complété par les réglages enregistrés (valeurs absentes ou invalides : défauts). */
    fun decode(s: Map<String, String>, base: AppState): AppState {
        val midi = MidiSettings(
            channel = s["midi.channel"]?.toIntOrNull() ?: -1,
            clockSync = s["midi.clockSync"] == "true",
            transportFollow = s["midi.transportFollow"] == "true",
            syncOffsetMs = s["midi.offsetMs"]?.toFloatOrNull() ?: 0f,
        )
        // Réglages d'export de la 0.3 (48 kHz / 24 bits par défaut) remplacés par 44,1 kHz / 16 bits.
        val exportV2 = s["export.v"] == "2"
        val export = ExportSettings(
            sampleRate = (if (exportV2) s["export.sampleRate"]?.toIntOrNull() else null)?.takeIf { it in ExportSettings.SAMPLE_RATES } ?: 44100,
            format = ExportFormat.PCM16,
            tailSeconds = s["export.tail"]?.toFloatOrNull() ?: 3f,
            loops = s["export.loops"]?.toIntOrNull() ?: 1,
            includeMetronome = s["export.metronome"] == "true",
        )
        return base.copy(
            midiSettings = midi,
            exportSettings = export,
            resolution = runCatching { GridResolution.valueOf(s["ui.resolution"] ?: "") }.getOrDefault(GridResolution.SIXTEENTH),
            metronomeOn = s["metronome.on"] == "true",
            midiAutoConnect = s["midi.auto"] != "false",
            padMap = PadMap.parse(s["pads.notes"], s["pads.actions"], s["pads.enabled"], s["pads.patterns"]),
            padPage = s["pads.page"]?.toIntOrNull()?.coerceAtLeast(0) ?: 0,
            logVerbose = s["log.verbose"] == "true",
            countInBars = s["record.countIn"]?.toIntOrNull()?.coerceIn(0, 2) ?: 1,
            keepScreenOn = s["play.keepScreenOn"] != "false",
            recordQuantize = s["record.quantize"] != "false",
            audioBufferFrames = s["audio.bufferFrames"]?.toIntOrNull()?.coerceAtLeast(0) ?: 0,
            audioDevice = s["audio.device"].orEmpty(),
            interpolation = Interpolation.entries.firstOrNull { it.name == s["audio.interpolation"] } ?: Interpolation.LINEAR,
        )
    }

    /** Nom de la dernière entrée MIDI utilisée (reconnexion automatique). */
    fun midiDeviceName(s: Map<String, String>): String = s["midi.deviceName"].orEmpty()

    /** Réglages à écrire : [previous] (clés inconnues gardées) mis à jour avec l'état [st]. */
    fun encode(st: AppState, midiDeviceName: String, previous: Map<String, String>): Map<String, String> {
        val values = previous.toMutableMap()
        values["midi.channel"] = st.midiSettings.channel.toString()
        values["midi.clockSync"] = st.midiSettings.clockSync.toString()
        values["midi.transportFollow"] = st.midiSettings.transportFollow.toString()
        values["midi.offsetMs"] = st.midiSettings.syncOffsetMs.toString()
        values["export.v"] = "2"
        values["export.sampleRate"] = st.exportSettings.sampleRate.toString()
        values["export.format"] = st.exportSettings.format.name
        values["export.tail"] = st.exportSettings.tailSeconds.toString()
        values["export.loops"] = st.exportSettings.loops.toString()
        values["export.metronome"] = st.exportSettings.includeMetronome.toString()
        values["ui.resolution"] = st.resolution.name
        values["metronome.on"] = st.metronomeOn.toString()
        values["session.songPath"] = st.songPath ?: ""
        values["midi.auto"] = st.midiAutoConnect.toString()
        values["midi.deviceName"] = midiDeviceName
        values.remove("midi.device")   // ancienne clé (identifiant instable)
        values["pads.notes"] = st.padMap.serializeNotes()
        values["pads.actions"] = st.padMap.serializeActions()
        values["pads.enabled"] = st.padMap.enabled.toString()
        values["pads.patterns"] = st.padMap.serializePatterns()
        values["pads.page"] = st.padPage.toString()
        values["log.verbose"] = st.logVerbose.toString()
        values["record.countIn"] = st.countInBars.toString()
        values["play.keepScreenOn"] = st.keepScreenOn.toString()
        values["record.quantize"] = st.recordQuantize.toString()
        values["audio.bufferFrames"] = st.audioBufferFrames.toString()
        values["audio.device"] = st.audioDevice
        values["audio.interpolation"] = st.interpolation.name
        return values
    }
}
