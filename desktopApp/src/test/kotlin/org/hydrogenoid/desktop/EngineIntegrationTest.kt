package org.hydrogenoid.desktop

import org.hydrogenoid.core.engine.ExportFormat
import org.hydrogenoid.core.engine.NativeAudioEngine
import org.hydrogenoid.core.engine.NativeBridge
import org.hydrogenoid.core.engine.NativeLibrary
import org.hydrogenoid.core.engine.RenderRequest
import org.hydrogenoid.core.format.H2SongFormat
import org.hydrogenoid.core.io.FileKitRepository
import org.hydrogenoid.core.model.PlaybackMode
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Chaîne complète Kotlin → JNI → moteur C++ : chargement d'un kit Hydrogen,
 * d'une chanson de démonstration d'Hydrogen, puis export WAV hors temps réel.
 */
class EngineIntegrationTest {

    private val resources = File(System.getProperty("h2.resources"))
    private val repo = File(System.getProperty("h2.repo"))

    init {
        NativeLibrary.ensureLoaded { System.load(File(resources, "linux-x64/libh2engine.so").absolutePath) }
    }

    private fun readWav(file: File): Triple<Int, Int, FloatArray> {
        RandomAccessFile(file, "r").use { raf ->
            val bytes = ByteArray(raf.length().toInt())
            raf.readFully(bytes)
            val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val rate = b.getInt(24)
            val bits = b.getShort(34).toInt()
            val dataSize = b.getInt(40)
            val frames = dataSize / (2 * bits / 8)
            val left = FloatArray(frames)
            for (i in 0 until frames) {
                val off = 44 + i * 2 * bits / 8
                left[i] = when (bits) {
                    16 -> b.getShort(off) / 32768f
                    24 -> ((bytes[off].toInt() and 0xFF) or ((bytes[off + 1].toInt() and 0xFF) shl 8) or (bytes[off + 2].toInt() shl 16)) / 8388608f
                    else -> b.getFloat(off)
                }
            }
            return Triple(rate, frames, left)
        }
    }

    private fun renderDemo(songFile: String, rate: Int, format: ExportFormat): Triple<Int, Int, FloatArray> {
        val kits = FileKitRepository(Files.createTempDirectory("kits").toFile(), bundledDirs = listOf(File(resources, "common/drumkits")))
        assertTrue(kits.list().any { it.name == "GMRockKit" })
        val song = H2SongFormat.parse(File(repo, "core/src/jvmTest/resources/hydrogen-tests/songs/$songFile").readText())
        val engine = NativeAudioEngine(48000)
        try {
            val report = engine.loadInstruments(song.instruments) { inst, ci, li ->
                kits.resolveSample(inst, inst.components[ci].layers[li], null)
            }
            assertEquals(emptyList(), report.missingSamples, "échantillons manquants")
            assertTrue(report.loadedLayers >= song.instruments.size, "couches chargées : ${report.loadedLayers}")
            engine.loadSong(song)
            engine.setMaster(song.volume, true)
            song.instruments.forEachIndexed { i, inst -> engine.setMix(i, inst.volume, inst.pan, inst.isMuted, inst.isSoloed) }
            val out = File.createTempFile("render", ".wav")
            val rc = engine.render(RenderRequest(out.absolutePath, rate, format, PlaybackMode.SONG, tailSeconds = 0f))
            assertEquals(0, rc)
            return readWav(out).also { out.delete() }
        } finally {
            engine.release()
        }
    }

    @Test
    fun hydrogenSampleEditsAreAppliedAtLoad() {
        // test_song_1.2.2 d'Hydrogen : Snare-Hardest.wav éditée (boucle 842–5513, 3 fois, enveloppes).
        val song = H2SongFormat.parse(File(repo, "core/src/jvmTest/resources/hydrogen-tests/songs/test_song_1.2.2.h2song").readText())
        val dir = Files.createTempDirectory("h2edit").toFile()
        val engine = NativeAudioEngine(44100)
        try {
            val kits = FileKitRepository(File(dir, "drumkits"), bundledDirs = listOf(File(resources, "common/drumkits")))
            engine.pollLogs()
            engine.loadInstruments(song.instruments) { inst, ci, li -> kits.resolveSample(inst, inst.components[ci].layers[li], null) }
            val edited = engine.pollLogs().filter { it.message.contains("Échantillon édité dans Hydrogen") }
            assertEquals(1, edited.size, edited.joinToString { it.message })
            // 5513 trames, puis 3 fois la boucle de 5513 - 842 = 4671 trames.
            assertTrue(edited.single().message.contains("19526 trames (boucles 3, enveloppes 2/2 points)"), edited.single().message)
        } finally {
            engine.release()
            dir.deleteRecursively()
        }
    }

    @Test
    fun sampleEditorOverviewFollowsTheEdits() {
        val snare = File(resources, "common/drumkits/GMRockKit/Snare-Hardest.wav").absolutePath
        val engine = NativeAudioEngine(44100)
        try {
            val original = assertNotNull(engine.sampleOverview(snare, 300, null))
            assertEquals(43956, original.frames)
            assertEquals(300, original.min.size)
            // Boucle avant 9000–22000 deux fois : 22000 + 2 × 13000 trames ; enveloppe jusqu'au silence.
            val edit = org.hydrogenoid.core.model.SampleEdit(
                isModified = true, loopFrame = 9000, endFrame = 22000, loops = 2, volumeEnvelope = listOf(0 to 0, 841 to 91),
            )
            val looped = assertNotNull(engine.sampleOverview(snare, 300, edit))
            assertEquals(48000, looped.frames)
            assertTrue(looped.max.last() < original.max.first() * 0.05f, "fin rendue silencieuse par l'enveloppe")
            assertEquals(null, engine.sampleOverview(File(resources, "absent.wav").absolutePath, 300, null))
        } finally {
            engine.release()
        }
    }

    @Test
    fun nativeLibraryAnswers() {
        assertEquals(10, NativeBridge.nVersion())
    }

    @Test
    fun rendersHydrogenDemoSong() {
        val song = H2SongFormat.parse(File(repo, "core/src/jvmTest/resources/hydrogen-tests/songs/GM_kit_demo1.h2song").readText())
        val (rate, frames, left) = renderDemo("GM_kit_demo1.h2song", 44100, ExportFormat.PCM16)
        assertEquals(44100, rate)
        // 11 mesures 4/4 à 115 BPM, coupées pile à la fin (traîne 0).
        val expected = (song.lengthInTicks * 44100.0 * 60.0 / (115.0 * 48.0)).toInt()
        assertTrue(abs(frames - expected) <= 1, "durée $frames trames, attendu $expected")
        val peak = left.maxOf { abs(it) }
        assertTrue(peak > 0.05f && peak <= 1f, "crête $peak")
        // Chaque mesure contient du son.
        val bar = expected / 11
        for (b in 0 until 11) {
            val energy = (b * bar until (b + 1) * bar).sumOf { (left[it] * left[it]).toDouble() }
            assertTrue(energy > 1.0, "mesure $b silencieuse")
        }
    }

    @Test
    fun rendersFlacKitAt48k24bit() {
        val (rate, frames, left) = renderDemo("TR808kit-demo.h2song", 48000, ExportFormat.PCM24)
        assertEquals(48000, rate)
        assertTrue(frames > 48000)
        assertTrue(left.maxOf { abs(it) } > 0.02f)
    }
}
