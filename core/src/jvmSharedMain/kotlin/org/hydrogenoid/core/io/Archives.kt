package org.hydrogenoid.core.io

import java.io.BufferedInputStream
import java.io.EOFException
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipInputStream

/**
 * Archives de kits : .h2drumkit (tar « pax » compressé gzip, format d'export
 * d'Hydrogen), .zip et tar simple. Le format est détecté sur le contenu.
 * Les chemins dangereux (absolus, « .. ») et les liens sont ignorés.
 */
object KitArchives {

    /** Limites d'une archive de kit, contre les archives piégées (« bombes zip »). */
    const val MAX_TOTAL_BYTES = 4_000_000_000L
    const val MAX_FILES = 20_000

    /** Compte ce qui est extrait et refuse l'archive au-delà des limites. */
    internal class Budget(private val maxBytes: Long = MAX_TOTAL_BYTES, private val maxFiles: Int = MAX_FILES) {
        var bytes = 0L
        var files = 0
        fun file() {
            if (++files > maxFiles) throw IllegalArgumentException("Archive refusée : plus de $maxFiles fichiers")
        }
        fun add(n: Long) {
            bytes += n
            if (bytes > maxBytes) throw IllegalArgumentException("Archive refusée : trop volumineuse une fois décompressée (plus de $maxBytes octets)")
        }
    }

    /** Extrait l'archive dans [targetDir] ; retourne le nombre de fichiers extraits. */
    fun extract(input: InputStream, targetDir: File): Int = extract(input, targetDir, Budget())

    internal fun extract(input: InputStream, targetDir: File, budget: Budget): Int {
        val buffered = if (input is BufferedInputStream) input else BufferedInputStream(input, 65536)
        buffered.mark(512)
        val probe = ByteArray(512)
        val count = readUpTo(buffered, probe, probe.size)
        buffered.reset()
        return when {
            count >= 4 && probe[0] == 0x50.toByte() && probe[1] == 0x4B.toByte() -> extractZip(buffered, targetDir, budget)
            count >= 2 && probe[0] == 0x1F.toByte() && probe[1] == 0x8B.toByte() -> {
                val n = extractTar(GZIPInputStream(buffered, 65536), targetDir, budget)
                if (n == 0) throw IllegalArgumentException("Archive gzip sans fichier (tar .h2drumkit attendu)")
                n
            }
            count >= 262 && String(probe, 257, 5, Charsets.US_ASCII) == "ustar" -> extractTar(buffered, targetDir, budget)
            else -> throw IllegalArgumentException("Format non reconnu (archive .h2drumkit, .zip ou .tar attendue)")
        }
    }

    /** Crée un .h2drumkit (tar.gz) contenant le dossier [kitDir] sous le nom [rootName]. */
    fun createH2Drumkit(kitDir: File, rootName: String, output: OutputStream) {
        GZIPOutputStream(output, 65536).use { gz ->
            val writer = TarWriter(gz)
            writer.directory("$rootName/")
            kitDir.walkTopDown().filter { it.isFile }.sortedBy { it.relativeTo(kitDir).path }.forEach { f ->
                val rel = f.relativeTo(kitDir).invariantSeparatorsPath
                writer.file("$rootName/$rel", f)
            }
            writer.finish()
        }
    }

    // ---- Lecture ----

    internal fun safeSegments(name: String): List<String>? {
        if (name.startsWith("/") || name.startsWith("\\")) return null
        if (name.length >= 2 && name[1] == ':') return null
        val segments = name.replace('\\', '/').split('/').filter { it.isNotBlank() && it != "." }
        if (segments.any { it == ".." }) return null
        return segments
    }

    private fun readUpTo(input: InputStream, buffer: ByteArray, length: Int): Int {
        var total = 0
        while (total < length) {
            val read = input.read(buffer, total, length - total)
            if (read < 0) break
            total += read
        }
        return total
    }

    private fun extractZip(input: InputStream, targetDir: File, budget: Budget): Int {
        var extracted = 0
        ZipInputStream(input).use { zip ->
            targetDir.mkdirs()
            var entry = zip.nextEntry
            while (entry != null) {
                val segments = safeSegments(entry.name)
                if (!segments.isNullOrEmpty()) {
                    val out = File(targetDir, segments.joinToString(File.separator))
                    if (entry.isDirectory) {
                        out.mkdirs()
                    } else {
                        out.parentFile?.mkdirs()
                        budget.file()
                        out.outputStream().use { copyCounting(zip, it, budget) }
                        extracted++
                    }
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }
        return extracted
    }

    private const val BLOCK = 512

    private fun extractTar(input: InputStream, targetDir: File, budget: Budget): Int {
        targetDir.mkdirs()
        var extracted = 0
        var longName: String? = null
        var paxPath: String? = null
        while (true) {
            val header = ByteArray(BLOCK)
            val n = readUpTo(input, header, BLOCK)
            if (n == 0) break
            if (n < BLOCK) throw EOFException("En-tête tar tronqué")
            if (header.all { it == 0.toByte() }) break
            val size = parseOctal(header, 124, 12)
            val type = header[156].toInt().toChar()
            val raw = cString(header, 0, 100)
            val prefix = cString(header, 345, 155)
            val headerName = if (prefix.isNotEmpty()) "$prefix/$raw" else raw
            if (type == 'L' || type == 'x' || type == 'g') {
                if (size > 1_000_000) throw IllegalArgumentException("En-tête tar invalide")
                val content = ByteArray(size.toInt())
                if (readUpTo(input, content, content.size) < content.size) throw EOFException("Tar tronqué")
                skip(input, padding(size))
                when (type) {
                    'L' -> longName = String(content, Charsets.UTF_8).trimEnd('\u0000', '\n', '\r')
                    'x' -> paxPath = parsePaxPath(content)
                }
                continue
            }
            val name = paxPath ?: longName ?: headerName
            paxPath = null
            longName = null
            val segments = safeSegments(name)
            when {
                segments.isNullOrEmpty() -> skip(input, size + padding(size))
                type == '5' -> {
                    File(targetDir, segments.joinToString(File.separator)).mkdirs()
                    skip(input, size + padding(size))
                }
                type == '0' || type == '\u0000' || type == '7' -> {
                    if (size < 0) throw IllegalArgumentException("En-tête tar invalide")
                    budget.file()
                    budget.add(size)
                    val out = File(targetDir, segments.joinToString(File.separator))
                    out.parentFile?.mkdirs()
                    out.outputStream().use { copyExactly(input, it, size) }
                    skip(input, padding(size))
                    extracted++
                }
                else -> skip(input, size + padding(size))
            }
        }
        return extracted
    }

    private fun padding(size: Long) = (BLOCK - size % BLOCK) % BLOCK

    private fun skip(input: InputStream, count: Long) {
        val buf = ByteArray(8192)
        var remaining = count
        while (remaining > 0) {
            val r = input.read(buf, 0, minOf(buf.size.toLong(), remaining).toInt())
            if (r < 0) throw EOFException("Archive tar tronquée")
            remaining -= r
        }
    }

    private fun copyCounting(input: InputStream, output: OutputStream, budget: Budget) {
        val buf = ByteArray(65536)
        while (true) {
            val r = input.read(buf)
            if (r < 0) break
            budget.add(r.toLong())
            output.write(buf, 0, r)
        }
    }

    private fun copyExactly(input: InputStream, output: OutputStream, size: Long) {
        val buf = ByteArray(65536)
        var remaining = size
        while (remaining > 0) {
            val r = input.read(buf, 0, minOf(buf.size.toLong(), remaining).toInt())
            if (r < 0) throw EOFException("Fichier tar tronqué")
            output.write(buf, 0, r)
            remaining -= r
        }
    }

    private fun parseOctal(h: ByteArray, offset: Int, length: Int): Long {
        // GNU base-256 encoding for large files.
        if (h[offset].toInt() and 0x80 != 0) {
            var v = 0L
            for (i in offset + 1 until offset + length) v = (v shl 8) or (h[i].toLong() and 0xFF)
            return v
        }
        val text = String(h, offset, length, Charsets.US_ASCII).trim('\u0000', ' ')
        if (text.isEmpty()) return 0
        return text.toLongOrNull(8) ?: throw IllegalArgumentException("Champ octal tar invalide : '$text'")
    }

    private fun cString(h: ByteArray, offset: Int, length: Int): String {
        var end = offset
        while (end < offset + length && h[end] != 0.toByte()) end++
        return String(h, offset, end - offset, Charsets.UTF_8)
    }

    private fun parsePaxPath(content: ByteArray): String? {
        var pos = 0
        var result: String? = null
        while (pos < content.size) {
            var space = pos
            while (space < content.size && content[space] != ' '.code.toByte()) space++
            if (space >= content.size) break
            val length = String(content, pos, space - pos, Charsets.US_ASCII).toIntOrNull() ?: break
            if (length <= 0 || pos + length > content.size) break
            val end = pos + length
            var eq = space + 1
            while (eq < end && content[eq] != '='.code.toByte()) eq++
            if (eq < end && String(content, space + 1, eq - space - 1, Charsets.US_ASCII) == "path") {
                var valueEnd = end
                if (valueEnd > eq + 1 && content[valueEnd - 1] == '\n'.code.toByte()) valueEnd--
                result = String(content, eq + 1, valueEnd - eq - 1, Charsets.UTF_8)
            }
            pos = end
        }
        return result
    }

    // ---- Écriture (ustar + extensions pax pour les noms longs ou non ASCII) ----

    private class TarWriter(val out: OutputStream) {
        fun directory(name: String) = entry(name, 0, '5') {}

        fun file(name: String, f: File) = entry(name, f.length(), '0') { o ->
            f.inputStream().use { it.copyTo(o) }
        }

        private fun entry(name: String, size: Long, type: Char, body: (OutputStream) -> Unit) {
            val nameBytes = name.toByteArray(Charsets.UTF_8)
            if (nameBytes.size > 100 || nameBytes.any { it < 0 }) {
                val record = paxRecord("path", name)
                out.write(header("././@PaxHeader", record.size.toLong(), 'x'))
                out.write(record)
                pad(record.size.toLong())
            }
            out.write(header(name, size, type))
            body(out)
            pad(size)
        }

        fun finish() {
            out.write(ByteArray(BLOCK * 2))
            out.flush()
        }

        private fun pad(size: Long) {
            val p = padding(size).toInt()
            if (p > 0) out.write(ByteArray(p))
        }

        private fun paxRecord(key: String, value: String): ByteArray {
            val payload = " $key=$value\n".toByteArray(Charsets.UTF_8)
            var length = payload.size + 1
            while (length.toString().length + payload.size != length) length = length.toString().length + payload.size
            return length.toString().toByteArray(Charsets.US_ASCII) + payload
        }

        private fun header(name: String, size: Long, type: Char): ByteArray {
            val h = ByteArray(BLOCK)
            val ascii = name.map { if (it.code in 32..126) it else '_' }.joinToString("").toByteArray(Charsets.US_ASCII)
            ascii.copyInto(h, 0, 0, minOf(100, ascii.size))
            octal(h, 100, 8, if (type == '5') 0x1ED else 0x1A4)   // 0755 / 0644
            octal(h, 108, 8, 0)
            octal(h, 116, 8, 0)
            octal(h, 124, 12, size)
            octal(h, 136, 12, System.currentTimeMillis() / 1000)
            for (i in 148 until 156) h[i] = ' '.code.toByte()
            h[156] = type.code.toByte()
            "ustar".toByteArray().copyInto(h, 257)
            h[263] = '0'.code.toByte()
            h[264] = '0'.code.toByte()
            val checksum = h.sumOf { it.toInt() and 0xFF }
            octal(h, 148, 7, checksum.toLong())
            h[155] = ' '.code.toByte()
            return h
        }

        private fun octal(h: ByteArray, offset: Int, length: Int, value: Long) {
            val s = value.toString(8).padStart(length - 1, '0')
            s.toByteArray(Charsets.US_ASCII).copyInto(h, offset, 0, length - 1)
            h[offset + length - 1] = 0
        }
    }
}
