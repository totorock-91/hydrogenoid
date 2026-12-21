package org.hydrogenoid.desktop

import org.hydrogenoid.core.HydrogenoidVersion
import org.hydrogenoid.core.engine.ExportFormat
import org.hydrogenoid.core.engine.NativeAudioEngine
import org.hydrogenoid.core.engine.NativeBridge
import org.hydrogenoid.core.engine.NativeLibrary
import org.hydrogenoid.core.engine.RenderRequest
import org.hydrogenoid.core.format.H2SongFormat
import org.hydrogenoid.core.format.MidiSongConverter
import org.hydrogenoid.core.io.FileKitRepository
import org.hydrogenoid.core.io.HttpOnlineKitService
import org.hydrogenoid.core.model.Note
import org.hydrogenoid.core.model.Pattern
import org.hydrogenoid.core.model.PlaybackMode
import org.hydrogenoid.core.model.Song
import java.io.File

/**
 * Ligne de commande (sans interface) :
 *   --version
 *   --selftest                         vérifie le moteur, les kits et l'export
 *   --render <chanson.h2song> <sortie.wav> [--rate 44100|48000] [--bits 16] [--tail 3] [--loops 1]
 *            [--mode chanson|pattern]    chanson par défaut, comme l'export d'Hydrogen
 *   --to-midi <chanson.h2song> <sortie.mid>
 *   --kits-en-ligne                    liste des kits publiés sur hydrogen-music.org
 *   --installer-kit <nom>              télécharge, vérifie et installe un de ces kits
 */
object Cli {
    fun run(args: Array<String>): Int = try {
        when (args[0]) {
            "--version" -> { println("Hydrogenoid ${HydrogenoidVersion.NAME}"); 0 }
            "--selftest" -> selfTest()
            "--render" -> render(args)
            "--to-midi" -> toMidi(args)
            "--kits-en-ligne" -> listOnlineKits()
            "--installer-kit" -> installOnlineKit(args)
            else -> { usage(); 2 }
        }
    } catch (t: Throwable) {
        System.err.println("Erreur : ${t.message}")
        1
    }

    private fun usage() {
        println(
            """
            Hydrogenoid ${HydrogenoidVersion.NAME}
              --version
              --selftest
              --render <chanson.h2song> <sortie.wav> [--rate 44100|48000] [--bits 16] [--tail 3] [--loops 1]
                  (défaut : 44 100 Hz, 16 bits — format d'import du TASCAM DP-008EX ; 24/32 bits possibles)
              --to-midi <chanson.h2song> <sortie.mid>
              --kits-en-ligne
              --installer-kit <nom du kit>
            """.trimIndent(),
        )
    }

    private fun option(args: Array<String>, name: String): String? = args.indexOf(name).takeIf { it >= 0 }?.let { args.getOrNull(it + 1) }

    private fun kits() = FileKitRepository(
        userKitsDir = File(DesktopPaths.dataDir, "drumkits"),
        readOnlyDirs = DesktopPaths.hydrogenKitDirs(),
        bundledDirs = DesktopPaths.bundledKitDirs(),
    )

    /**
     * Rendu WAV d'une chanson. Comme l'export d'Hydrogen, le mode chanson est utilisé dès que la
     * séquence n'est pas vide (quel que soit le mode enregistré), sauf [patternMode].
     */
    internal fun renderSong(
        song: Song, songPath: String?, out: File, rate: Int, format: ExportFormat, tail: Float, loops: Int,
        patternMode: Boolean = false, repo: FileKitRepository = kits(),
    ): Int {
        NativeLibrary.ensureLoaded { DesktopPaths.loadNativeLibrary() }
        val engine = NativeAudioEngine(rate)
        try {
            val report = engine.loadInstruments(song.instruments) { inst, ci, li ->
                repo.resolveSample(inst, inst.components[ci].layers[li], songPath)
            }
            if (report.missingSamples.isNotEmpty()) {
                System.err.println("Échantillons introuvables (${report.missingSamples.size}) : ${report.missingSamples.take(5)}")
            }
            engine.loadSong(song)
            song.instruments.forEachIndexed { i, inst ->
                engine.setMix(i, inst.volume, inst.pan, inst.isMuted, inst.isSoloed)
                engine.setCompressor(i, inst.compressor)
                engine.setReverb(i, inst.reverb)
            }
            engine.setMaster(song.volume, song.masterLimiter)
            engine.setPatternSelection(listOf(0), true)
            val mode = if (!patternMode && song.sequence.isNotEmpty()) PlaybackMode.SONG else PlaybackMode.PATTERN
            return engine.render(RenderRequest(out.absolutePath, rate, format, mode, loops, tail))
        } finally {
            engine.release()
        }
    }

    private fun render(args: Array<String>): Int {
        val input = File(args.getOrNull(1) ?: return 2.also { usage() })
        val output = File(args.getOrNull(2) ?: return 2.also { usage() })
        val song = H2SongFormat.parse(input.readText())
        val rate = option(args, "--rate")?.toIntOrNull() ?: 44100
        require(rate in 8000..192000) { "fréquence invalide : $rate" }
        val format = when (option(args, "--bits")) {
            "24" -> ExportFormat.PCM24
            "32" -> ExportFormat.FLOAT32
            else -> ExportFormat.PCM16
        }
        val patternMode = when (option(args, "--mode")) {
            null, "chanson", "song" -> false
            "pattern" -> true
            else -> throw IllegalArgumentException("mode inconnu : ${option(args, "--mode")} (chanson ou pattern)")
        }
        val rc = renderSong(
            song, input.absolutePath, output, rate, format,
            option(args, "--tail")?.toFloatOrNull() ?: 3f, option(args, "--loops")?.toIntOrNull() ?: 1, patternMode,
        )
        if (rc == 0) println("Écrit : ${output.absolutePath} (${output.length() / 1024} Kio)") else System.err.println("Échec du rendu (code $rc)")
        return if (rc == 0) 0 else 1
    }

    private fun onlineService() = HttpOnlineKitService(
        cacheDir = File(DesktopPaths.dataDir, "cache"), tempDir = File(DesktopPaths.dataDir, "tmp/downloads"),
        userAgent = "Hydrogenoid/${HydrogenoidVersion.NAME} (${if (DesktopPaths.isWindows) "Windows" else "Linux"})",
    )

    private fun listOnlineKits(): Int {
        val index = onlineService().fetchIndex()
        println("${index.kits.size} kits (${index.source}) :")
        for (k in index.kits) {
            val size = if (k.sizeBytes > 0) "%.1f Mo".format(k.sizeBytes / 1048576.0) else "taille inconnue"
            println("  ${k.name}  —  $size, ${k.author.ifBlank { "auteur inconnu" }}${if (k.sha256.isNotEmpty()) "" else " (sans empreinte)"}")
        }
        return 0
    }

    private fun installOnlineKit(args: Array<String>): Int {
        val name = args.drop(1).joinToString(" ").ifBlank { return 2.also { usage() } }
        val service = onlineService()
        val kit = service.fetchIndex().kits.firstOrNull { it.name.equals(name, ignoreCase = true) }
            ?: error("kit « $name » absent de la liste (voir --kits-en-ligne)")
        var lastPercent = -1
        val source = service.download(kit) { done, total ->
            val percent = if (total > 0) (done * 100 / total).toInt() else -1
            if (percent / 10 != lastPercent / 10) {
                lastPercent = percent
                println("  ${done / 1024} Kio${if (total > 0) " / ${total / 1024} Kio" else ""}")
            }
        }
        try {
            val info = kits().install(source)
            println("Installé : ${info.name} (${info.instrumentCount} instruments) dans ${info.directory}")
        } finally {
            service.cleanup(source)
        }
        return 0
    }

    private fun toMidi(args: Array<String>): Int {
        val input = File(args.getOrNull(1) ?: return 2.also { usage() })
        val output = File(args.getOrNull(2) ?: return 2.also { usage() })
        val song = H2SongFormat.parse(input.readText())
        output.writeBytes(MidiSongConverter.export(song, multiTrack = true))
        println("Écrit : ${output.absolutePath}")
        return 0
    }

    private fun selfTest(): Int {
        println("Hydrogenoid ${HydrogenoidVersion.NAME} — ${System.getProperty("os.name")} ${System.getProperty("os.arch")}, Java ${System.getProperty("java.version")}")
        NativeLibrary.ensureLoaded { DesktopPaths.loadNativeLibrary() }
        println("Moteur natif : version ${NativeBridge.nVersion()}")
        val repo = kits()
        val list = repo.list()
        println("Kits : ${list.joinToString { it.name }}")
        val info = list.firstOrNull { it.name == "GMRockKit" } ?: list.firstOrNull() ?: error("aucun kit trouvé")
        val kit = repo.load(info.directory)
        val beat = Pattern(
            name = "Test",
            notes = listOf(Note(0, kit.instruments[0].id, 1f), Note(96, kit.instruments.getOrElse(2) { kit.instruments[0] }.id, 0.9f)),
        )
        val song = Song(instruments = kit.instruments, patterns = listOf(beat), sequence = listOf(listOf(0)), bpm = 120f, mode = PlaybackMode.SONG)
        val out = File(DesktopPaths.dataDir, "selftest.wav")
        val rc = renderSong(song, null, out, 48000, ExportFormat.PCM16, 0f, 1)
        // Une mesure 4/4 à 120 BPM = 2 s = 96 000 trames.
        val frames = (out.length() - 44) / 4
        out.delete()
        val ok = rc == 0 && frames == 96000L
        println("Rendu d'une mesure : code $rc, $frames trames — ${if (ok) "OK" else "ÉCHEC"}")
        return if (ok) 0 else 1
    }
}
