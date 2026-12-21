package org.hydrogenoid.core

import org.hydrogenoid.core.app.OnlineKitIndexParser
import org.hydrogenoid.core.app.OnlineLibraryParser
import org.hydrogenoid.core.format.DrumkitFormat
import org.hydrogenoid.core.format.FormatException
import org.hydrogenoid.core.format.Json.JsonException
import org.hydrogenoid.core.format.MidiFormatException
import org.hydrogenoid.core.xml.XmlParseException
import org.hydrogenoid.core.format.H2PatternFormat
import org.hydrogenoid.core.format.H2SongFormat
import org.hydrogenoid.core.format.Json
import org.hydrogenoid.core.format.MidiFileReader
import org.hydrogenoid.core.format.MidiSongConverter
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Fichiers abîmés (téléchargement coupé, carte SD, édition à la main) : chaque lecteur doit
 * soit lire, soit refuser proprement, vite, sans erreur de la JVM (pile, mémoire) ni blocage.
 * Mutations déterministes (graine fixe) des fichiers de test d'Hydrogen et des index en ligne.
 */
class ParserFuzzTest {
    private val res = File("src/jvmTest/resources")
    private val iterations = System.getProperty("h2.fuzz")?.toIntOrNull() ?: 150

    private class Case(val name: String, val bytes: ByteArray, val parse: (ByteArray) -> Unit)

    private fun text(f: (String) -> Unit): (ByteArray) -> Unit = { f(it.decodeToString()) }

    private fun cases(): List<Case> {
        val out = mutableListOf<Case>()
        val songs = File(res, "hydrogen-tests/songs").listFiles().orEmpty().filter { it.extension == "h2song" }.sortedBy { it.name }
        songs.take(6).forEach { out += Case("chanson ${it.name}", it.readBytes(), text { s -> H2SongFormat.parse(s) }) }
        File(res, "hydrogen-tests/patterns").listFiles().orEmpty().sortedBy { it.name }
            .forEach { out += Case("pattern ${it.name}", it.readBytes(), text { s -> H2PatternFormat.parse(s) }) }
        File(res, "hydrogen-tests/kits").walk().filter { it.name == "drumkit.xml" }.sortedBy { it.path }.take(3)
            .forEach { out += Case("kit ${it.parentFile.name}", it.readBytes(), text { s -> DrumkitFormat.parse(s, it.parentFile.path) }) }
        File(res, "online/index-sample.json").let { out += Case("index des kits", it.readBytes(), text { s -> OnlineKitIndexParser.parse(s) }) }
        File(res, "online/drumkit_list-sample.xml").let { out += Case("liste XML des kits", it.readBytes(), text { s -> OnlineKitIndexParser.parse(s) }) }
        File(res, "online/library-sample.json").let { out += Case("index des patterns", it.readBytes(), text { s -> OnlineLibraryParser.parse(s) }) }
        File(res, "online/index-sample.json").let { out += Case("JSON", it.readBytes(), text { s -> Json.parse(s) }) }
        val demo = H2SongFormat.parse(File(res, "hydrogen-tests/songs/GM_kit_demo1.h2song").readText())
        out += Case("MIDI", MidiSongConverter.export(demo, multiTrack = true), { b -> MidiFileReader.read(b) })
        out += Case("MIDI importé", MidiSongConverter.export(demo, multiTrack = false), { b -> MidiSongConverter.import(b, demo, "MIDI") })
        return out
    }

    private fun mutate(input: ByteArray, r: Random): ByteArray {
        var b = input.copyOf()
        when (r.nextInt(7)) {
            0 -> repeat(1 + r.nextInt(8)) { if (b.isNotEmpty()) b[r.nextInt(b.size)] = (b[r.nextInt(b.size)].toInt() xor (1 shl r.nextInt(8))).toByte() }
            1 -> b = b.copyOf(r.nextInt(b.size + 1))                                       // tronqué
            2 -> { val at = r.nextInt(b.size + 1); b = b.copyOfRange(0, at) + r.nextBytes(1 + r.nextInt(48)) + b.copyOfRange(at, b.size) }
            3 -> if (b.size > 2) { val at = r.nextInt(b.size - 1); val n = 1 + r.nextInt(minOf(200, b.size - at - 1)); b = b.copyOfRange(0, at) + b.copyOfRange(at + n, b.size) }
            4 -> {                                                                           // un nombre remplacé par une valeur extrême
                val s = b.decodeToString()
                val m = Regex("-?\\d+(\\.\\d+)?").findAll(s).toList()
                if (m.isNotEmpty()) {
                    val hit = m[r.nextInt(m.size)]
                    val v = listOf("-1", "0", "999999999", "-2147483648", "1e308", "NaN", "-0.0", "4294967296", "")[r.nextInt(9)]
                    b = (s.substring(0, hit.range.first) + v + s.substring(hit.range.last + 1)).encodeToByteArray()
                }
            }
            5 -> {                                                                           // balise ou accolade dupliquée/retirée
                val s = b.decodeToString()
                val marks = s.indices.filter { s[it] == '<' || s[it] == '{' || s[it] == '[' }
                if (marks.isNotEmpty()) {
                    val at = marks[r.nextInt(marks.size)]
                    b = (if (r.nextBoolean()) s.substring(0, at) + s.substring(at + 1) else s.substring(0, at) + s[at] + s.substring(at)).encodeToByteArray()
                }
            }
            else -> {                                                                        // un bloc répété (fichier très imbriqué)
                if (b.size > 4) {
                    val at = r.nextInt(b.size - 2)
                    val n = 1 + r.nextInt(minOf(64, b.size - at))
                    val chunk = b.copyOfRange(at, at + n)
                    var add = ByteArray(0)
                    repeat(1 + r.nextInt(200)) { add += chunk }
                    b = b.copyOfRange(0, at) + add + b.copyOfRange(at, b.size)
                }
            }
        }
        return b
    }

    @Test
    fun corruptedFilesAreReadOrRefusedQuickly() {
        val pool = Executors.newSingleThreadExecutor { r -> Thread(null, r, "fuzz", 512L * 1024).apply { isDaemon = true } }
        val problems = mutableListOf<String>()
        val refusedBy = sortedMapOf<String, Int>()
        var total = 0
        try {
            for (case in cases()) {
                val r = Random(case.name.hashCode().toLong() xor 0x5EED)
                repeat(iterations) { k ->
                    val input = mutate(case.bytes, r)
                    total++
                    val future = pool.submit<Throwable?> { runCatching { case.parse(input) }.exceptionOrNull() }
                    val error = try {
                        future.get(5, TimeUnit.SECONDS)
                    } catch (e: TimeoutException) {
                        problems += "${case.name} n°$k : plus de 5 s (blocage ?)"
                        future.cancel(true)
                        return@repeat
                    }
                    if (error != null) {
                        refusedBy.merge(error::class.simpleName ?: "?", 1, Int::plus)
                        // Refus attendu : une erreur de format, avec un message lisible pour l'utilisateur.
                        val expected = error is FormatException || error is XmlParseException ||
                            error is JsonException || error is MidiFormatException || error is IllegalArgumentException
                        if (!expected) {
                            problems += "${case.name} n°$k : ${error::class.simpleName} (${error.message?.take(120)}) " +
                                "à ${error.stackTrace.firstOrNull { it.className.startsWith("org.hydrogenoid") }}"
                        }
                    }
                }
            }
        } finally {
            pool.shutdownNow()
        }
        println("Fuzzing des lecteurs : $total fichiers abîmés ; refus par type : $refusedBy")
        assertTrue(problems.isEmpty(), "Problèmes :\n" + problems.take(20).joinToString("\n"))
    }
}
