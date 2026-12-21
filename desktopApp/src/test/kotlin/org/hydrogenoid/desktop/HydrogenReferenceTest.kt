package org.hydrogenoid.desktop

import org.hydrogenoid.core.engine.ExportFormat
import org.hydrogenoid.core.engine.NativeLibrary
import org.hydrogenoid.core.format.H2SongFormat
import org.hydrogenoid.core.format.MidiFileReader
import org.hydrogenoid.core.format.MidiSongConverter
import org.hydrogenoid.core.io.FileKitRepository
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Tests fonctionnels d'Hydrogen 1.2.7 (src/tests/FunctionalTests.cpp) rejoués avec notre moteur :
 * même rendu que la référence d'Hydrogen, au critère d'Hydrogen (même nombre de trames,
 * chaque échantillon 16 bits à ±1).
 */
class HydrogenReferenceTest {
    private val resources = File(System.getProperty("h2.resources"))
    private val functional = File(System.getProperty("h2.repo"), "core/src/jvmTest/resources/hydrogen-tests/functional")

    init {
        NativeLibrary.ensureLoaded { System.load(File(resources, "linux-x64/libh2engine.so").absolutePath) }
    }

    @Test
    fun velocityAutomationAudioMatchesHydrogen() {
        val song = H2SongFormat.parse(File(functional, "velocityautomation.h2song").readText())
        val dir = Files.createTempDirectory("h2ref").toFile()
        try {
            val out = File(dir, "velocityautomation.wav")
            val kits = FileKitRepository(File(dir, "drumkits"), bundledDirs = listOf(File(resources, "common/drumkits")))
            assertEquals(0, Cli.renderSong(song, null, out, 44100, ExportFormat.PCM16, tail = 3f, loops = 1, repo = kits))
            val ours = readPcm16(out)
            val reference = readPcm16(File(functional, "velocityautomation.ref.wav"))
            assertEquals(reference.size / 2, ours.size / 2, "nombre de trames (Hydrogen : ${reference.size / 2})")
            var outside = 0
            var worst = 0
            for (i in reference.indices) {
                val d = kotlin.math.abs(reference[i] - ours[i])
                if (d > 1) outside++
                worst = maxOf(worst, d)
            }
            assertEquals(0, outside, "échantillons à plus de ±1 de la référence (écart max $worst)")
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun velocityAutomationMidiVelocitiesMatchHydrogen() {
        val song = H2SongFormat.parse(File(functional, "velocityautomation.h2song").readText())
        fun notes(bytes: ByteArray) = MidiFileReader.read(bytes).tracks.flatMap { track ->
            track.events.filter { (it.status and 0xF0) == 0x90 && it.data2 > 0 }.map { Triple(it.tick, it.data1, it.data2) }
        }.sortedWith(compareBy({ it.first }, { it.second }))
        val ours = notes(MidiSongConverter.export(song, multiTrack = true))
        // Hydrogen écrit 129 (octet invalide en MIDI) quand 127 × vélocité × automation dépasse 127 :
        // lu sans masque, puis borné à 127 comme le fait notre export.
        val reference = rawNoteOns(File(functional, "smf1.velocityautomation.ref.mid").readBytes())
            .map { Triple(it.first, it.second, minOf(127, it.third)) }
        assertTrue(reference.any { it.third == 127 } && rawNoteOns(File(functional, "smf1.velocityautomation.ref.mid").readBytes()).any { it.third > 127 })
        assertTrue(reference.size == 32, "32 notes dans la référence (${reference.size})")
        assertEquals(reference, ours)
    }

    /** Notes (tick, note, vélocité) d'un fichier MIDI simple, octets de données lus tels quels. */
    private fun rawNoteOns(b: ByteArray): List<Triple<Long, Int, Int>> {
        fun u(i: Int) = b[i].toInt() and 0xFF
        val tracks = (u(10) shl 8) or u(11)
        val out = mutableListOf<Triple<Long, Int, Int>>()
        var pos = 14
        repeat(tracks) {
            val len = (u(pos + 4) shl 24) or (u(pos + 5) shl 16) or (u(pos + 6) shl 8) or u(pos + 7)
            var i = pos + 8
            val end = i + len
            var tick = 0L
            var status = 0
            while (i < end) {
                var delta = 0L
                do { val c = u(i++); delta = (delta shl 7) or (c and 0x7F).toLong() } while (c and 0x80 != 0)
                tick += delta
                if (u(i) == 0xFF) {
                    var l = 0
                    i += 2
                    do { val c = u(i++); l = (l shl 7) or (c and 0x7F) } while (c and 0x80 != 0)
                    i += l
                    continue
                }
                if (u(i) and 0x80 != 0) status = u(i++)
                val hi = status and 0xF0
                if (hi == 0xC0 || hi == 0xD0) { i += 1; continue }
                if (hi == 0x90 && u(i + 1) > 0) out += Triple(tick, u(i), u(i + 1))
                i += 2
            }
            pos = end
        }
        return out.sortedWith(compareBy({ it.first }, { it.second }))
    }

    /** Échantillons 16 bits d'un WAV PCM (premier bloc « data »). */
    private fun readPcm16(file: File): IntArray {
        val bytes = file.readBytes()
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var pos = 12
        while (pos + 8 <= bytes.size) {
            val id = String(bytes, pos, 4, Charsets.US_ASCII)
            val size = b.getInt(pos + 4)
            if (id == "data") {
                val n = size / 2
                return IntArray(n) { b.getShort(pos + 8 + it * 2).toInt() }
            }
            pos += 8 + size + (size and 1)
        }
        error("pas de données dans ${file.name}")
    }
}
