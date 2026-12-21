package org.hydrogenoid.core.format

import org.hydrogenoid.core.model.CompressorSettings
import org.hydrogenoid.core.model.Drumkit
import org.hydrogenoid.core.model.DrumkitComponent
import org.hydrogenoid.core.model.Instrument
import org.hydrogenoid.core.model.InstrumentComponent
import org.hydrogenoid.core.model.Layer
import org.hydrogenoid.core.model.Note
import org.hydrogenoid.core.model.Pattern
import org.hydrogenoid.core.model.PatternModeKind
import org.hydrogenoid.core.model.PlaybackMode
import org.hydrogenoid.core.model.ReverbSettings
import org.hydrogenoid.core.model.SampleEdit
import org.hydrogenoid.core.model.SampleSelection
import org.hydrogenoid.core.model.Song
import org.hydrogenoid.core.model.TICKS_PER_BAR
import org.hydrogenoid.core.model.TempoMarker
import org.hydrogenoid.core.model.TimelineTag
import org.hydrogenoid.core.xml.XmlElement
import org.hydrogenoid.core.xml.XmlParser
import org.hydrogenoid.core.xml.XmlWriter

/** Version de format écrite dans les fichiers : celle d'Hydrogen stable. */
const val HYDROGEN_FORMAT_VERSION = "1.2.7"

class FormatException(message: String) : Exception(message)

/** Noms des hauteurs d'Hydrogen (Note::__key_str). */
object NoteKey {
    val NAMES = listOf("C", "Cs", "D", "Ef", "E", "F", "Fs", "G", "Af", "A", "Bf", "B")

    fun format(key: Int, octave: Int): String = NAMES[key.coerceIn(0, 11)] + octave.coerceIn(-3, 3)

    /** « C0 », « Fs-1 »… → (key, octave). Valeurs invalides → (0, 0). */
    fun parse(text: String): Pair<Int, Int> {
        val s = text.trim()
        if (s.length < 2) return 0 to 0
        var keyPart = s.dropLast(1)
        var octavePart = s.takeLast(1)
        if (keyPart.endsWith("-")) {
            keyPart = keyPart.dropLast(1)
            octavePart = "-$octavePart"
        }
        val key = NAMES.indexOf(keyPart).takeIf { it >= 0 } ?: 0
        val octave = (octavePart.toIntOrNull() ?: 0).coerceIn(-3, 3)
        return key to octave
    }
}

/** Panoramique ancien format (pan_L, pan_R) → valeur unique (Sampler::getRatioPan). */
fun ratioPan(panL: Float, panR: Float): Float {
    if (panL < 0f || panR < 0f || (panL == 0f && panR == 0f)) return 0f
    val pan = if (panL >= panR) panR / panL - 1f else 1f - panL / panR
    // Arrondi au millionième : supprime l'erreur flottante de la conversion.
    return (kotlin.math.round(pan * 1_000_000.0) / 1_000_000.0).toFloat()
}

/** Valeur unique → (pan_L, pan_R), comme Hydrogen 1.2 l'écrit pour la rétrocompatibilité. */
fun panToLR(pan: Float): Pair<Float, Float> = if (pan >= 0f) (1f - pan) to 1f else 1f to (pan + 1f)

internal object InstrumentXml {

    fun parseLayer(e: XmlElement): Layer {
        val edit = if (e.has("ismodified")) {
            SampleEdit(
                isModified = e.bool("ismodified", false),
                mode = e.string("smode", "forward"),
                startFrame = e.int("startframe", 0),
                loopFrame = e.int("loopframe", 0),
                loops = e.int("loops", 0),
                endFrame = e.int("endframe", 0),
                useRubber = e.int("userubber", 0),
                rubberDivider = e.float("rubberdivider", 1f),
                rubberCSettings = e.int("rubberCsettings", 4),
                rubberPitch = e.float("rubberPitch", 1f),
                volumeEnvelope = e.childrenNamed("volume").map { it.int("volume-position", 0) to it.int("volume-value", 0) },
                panEnvelope = e.childrenNamed("pan").map { it.int("pan-position", 0) to it.int("pan-value", 0) },
            ).takeIf { it != SampleEdit() }
        } else {
            null
        }
        return Layer(
            filename = e.string("filename").trim(),
            minVelocity = e.float("min", 0f).coerceIn(0f, 1f),
            maxVelocity = e.float("max", 1f).coerceIn(0f, 1f),
            gain = e.float("gain", 1f),
            pitch = e.float("pitch", 0f),
            sampleEdit = edit,
        )
    }

    fun parseSelection(text: String?): SampleSelection? = when (text?.trim()) {
        "VELOCITY" -> SampleSelection.VELOCITY
        "ROUND_ROBIN" -> SampleSelection.ROUND_ROBIN
        "RANDOM" -> SampleSelection.RANDOM
        else -> null
    }

    /** Retourne null si l'instrument n'a pas d'identifiant (comme Hydrogen). */
    fun parse(e: XmlElement, defaultKitName: String = ""): Instrument? {
        val idText = e.child("id")?.text?.trim() ?: return null
        val id = idText.toIntOrNull() ?: idText.toFloatOrNull()?.toInt() ?: return null

        val pan = when {
            e.has("pan") -> e.float("pan", 0f)
            e.has("pan_L") && e.has("pan_R") -> ratioPan(e.float("pan_L", 1f), e.float("pan_R", 1f))
            else -> 0f
        }.coerceIn(-1f, 1f)

        val componentElements = e.childrenNamed("instrumentComponent")
        val components = when {
            componentElements.isNotEmpty() -> componentElements.mapIndexed { index, c ->
                InstrumentComponent(
                    componentId = c.int("component_id", index),
                    gain = c.float("gain", 1f),
                    layers = c.childrenNamed("layer").map { parseLayer(it) }.take(32),
                )
            }
            e.has("filename") -> listOf(
                // Format antérieur à 0.9.0 : un seul échantillon par instrument.
                InstrumentComponent(layers = listOf(Layer(filename = e.string("filename").trim()))),
            )
            e.childrenNamed("layer").isNotEmpty() -> listOf(
                InstrumentComponent(layers = e.childrenNamed("layer").map { parseLayer(it) }.take(32)),
            )
            else -> emptyList()
        }

        val selection = parseSelection(e.child("sampleSelectionAlgo")?.text)
            ?: parseSelection(componentElements.firstOrNull()?.child("sampleSelectionAlgo")?.text)
            ?: SampleSelection.VELOCITY

        val fx = (1..4).map { e.float("FX${it}Level", 0f) }

        val ext = e.child("hydrogenoid")
        return Instrument(
            id = id,
            name = e.string("name", "Instrument $id").ifBlank { "Instrument $id" },
            volume = e.float("volume", 1f).coerceIn(0f, 2f),
            pan = pan,
            gain = e.float("gain", 1f).coerceIn(0f, 10f),
            isMuted = e.bool("isMuted", false),
            isSoloed = e.bool("isSoloed", false),
            applyVelocity = e.bool("applyVelocity", true),
            filterActive = e.bool("filterActive", true),
            filterCutoff = e.float("filterCutoff", 1f).coerceIn(0f, 1f),
            filterResonance = e.float("filterResonance", 0f).coerceIn(0f, 1f),
            pitchOffset = e.float("pitchOffset", 0f).coerceIn(-24.5f, 24.5f),
            randomPitchFactor = e.float("randomPitchFactor", 0f).coerceIn(0f, 1f),
            attack = e.int("Attack", 0).coerceIn(0, 100000),
            decay = e.int("Decay", 0).coerceIn(0, 100000),
            sustain = e.float("Sustain", 1f).coerceIn(0f, 1f),
            release = e.int("Release", 1000).coerceIn(256, 100256),
            muteGroup = e.int("muteGroup", -1),
            midiOutChannel = e.int("midiOutChannel", -1),
            midiOutNote = e.int("midiOutNote", 36 + id).coerceIn(0, 127),
            isStopNote = e.bool("isStopNote", true),
            sampleSelection = selection,
            hihatGroup = e.int("isHihat", -1),
            lowerCc = e.int("lower_cc", 0),
            higherCc = e.int("higher_cc", 127),
            fxLevels = fx,
            components = components,
            drumkitName = e.string("drumkit", defaultKitName).ifBlank { defaultKitName },
            drumkitPath = e.string("drumkitPath"),
            type = e.string("type"),
            compressor = ext?.child("compressor")?.let { parseCompressor(it) } ?: CompressorSettings(),
            reverb = ext?.child("reverb")?.let { parseReverb(it) } ?: ReverbSettings(),
        )
    }

    private fun XmlElement.attrFloat(name: String, default: Float): Float =
        attributes[name]?.toFloatOrNull()?.takeIf { it.isFinite() } ?: default

    private fun parseCompressor(e: XmlElement) = CompressorSettings(
        enabled = e.attributes["enabled"] == "true",
        thresholdDb = e.attrFloat("threshold", -18f),
        ratio = e.attrFloat("ratio", 4f),
        attackMs = e.attrFloat("attack", 10f),
        releaseMs = e.attrFloat("release", 120f),
        kneeDb = e.attrFloat("knee", 6f),
        makeupDb = e.attrFloat("makeup", 0f),
    )

    private fun parseReverb(e: XmlElement) = ReverbSettings(
        enabled = e.attributes["enabled"] == "true",
        roomSize = e.attrFloat("room", 0.5f),
        damping = e.attrFloat("damping", 0.5f),
        wet = e.attrFloat("wet", 0.25f),
        dry = e.attrFloat("dry", 1f),
        width = e.attrFloat("width", 1f),
        preDelayMs = e.attrFloat("predelay", 0f),
    )

    /**
     * Écrit un instrument dans l'ordre d'Hydrogen 1.2.7 (Instrument::save_to).
     * [full] : version chanson (chemins de kit, détails des échantillons, extensions).
     */
    fun write(parent: XmlElement, inst: Instrument, full: Boolean, layerName: (Layer) -> String) {
        parent.node("instrument") {
            add("id", inst.id)
            add("name", inst.name)
            if (inst.type.isNotEmpty()) add("type", inst.type)
            if (full) {
                add("drumkitPath", inst.drumkitPath)
                add("drumkit", inst.drumkitName)
            }
            add("volume", inst.volume)
            add("isMuted", inst.isMuted)
            add("isSoloed", inst.isSoloed)
            // Comme Hydrogen 1.2.7 : pan_L/pan_R (conversion sans perte, lisible par
            // toutes les versions et conforme au schéma XSD des kits).
            val (l, r) = panToLR(inst.pan)
            add("pan_L", l)
            add("pan_R", r)
            add("pitchOffset", inst.pitchOffset)
            add("randomPitchFactor", inst.randomPitchFactor)
            add("gain", inst.gain)
            add("applyVelocity", inst.applyVelocity)
            add("filterActive", inst.filterActive)
            add("filterCutoff", inst.filterCutoff)
            add("filterResonance", inst.filterResonance)
            add("Attack", inst.attack)
            add("Decay", inst.decay)
            add("Sustain", inst.sustain)
            add("Release", inst.release)
            add("muteGroup", inst.muteGroup)
            add("midiOutChannel", inst.midiOutChannel)
            add("midiOutNote", inst.midiOutNote)
            add("isStopNote", inst.isStopNote)
            add("sampleSelectionAlgo", inst.sampleSelection.name)
            add("isHihat", inst.hihatGroup)
            add("lower_cc", inst.lowerCc)
            add("higher_cc", inst.higherCc)
            for (i in 0 until 4) add("FX${i + 1}Level", inst.fxLevels.getOrElse(i) { 0f })
            for (component in inst.components) {
                node("instrumentComponent") {
                    add("component_id", component.componentId)
                    add("gain", component.gain)
                    for (layer in component.layers) writeLayer(this, layer, full, layerName(layer))
                }
            }
            if (full && (inst.compressor != CompressorSettings() || inst.reverb != ReverbSettings())) {
                node("hydrogenoid") {
                    node("compressor") {
                        val c = inst.compressor
                        attributes["enabled"] = c.enabled.toString()
                        attributes["threshold"] = XmlElement.formatFloat(c.thresholdDb)
                        attributes["ratio"] = XmlElement.formatFloat(c.ratio)
                        attributes["attack"] = XmlElement.formatFloat(c.attackMs)
                        attributes["release"] = XmlElement.formatFloat(c.releaseMs)
                        attributes["knee"] = XmlElement.formatFloat(c.kneeDb)
                        attributes["makeup"] = XmlElement.formatFloat(c.makeupDb)
                    }
                    node("reverb") {
                        val r = inst.reverb
                        attributes["enabled"] = r.enabled.toString()
                        attributes["room"] = XmlElement.formatFloat(r.roomSize)
                        attributes["damping"] = XmlElement.formatFloat(r.damping)
                        attributes["wet"] = XmlElement.formatFloat(r.wet)
                        attributes["dry"] = XmlElement.formatFloat(r.dry)
                        attributes["width"] = XmlElement.formatFloat(r.width)
                        attributes["predelay"] = XmlElement.formatFloat(r.preDelayMs)
                    }
                }
            }
        }
    }

    private fun writeLayer(parent: XmlElement, layer: Layer, full: Boolean, filename: String) {
        parent.node("layer") {
            add("filename", filename)
            add("min", layer.minVelocity)
            add("max", layer.maxVelocity)
            add("gain", layer.gain)
            add("pitch", layer.pitch)
            if (full) {
                val e = layer.sampleEdit ?: SampleEdit()
                add("ismodified", e.isModified)
                add("smode", e.mode)
                add("startframe", e.startFrame)
                add("loopframe", e.loopFrame)
                add("loops", e.loops)
                add("endframe", e.endFrame)
                add("userubber", e.useRubber)
                add("rubberdivider", e.rubberDivider)
                add("rubberCsettings", e.rubberCSettings)
                add("rubberPitch", e.rubberPitch)
                for ((pos, value) in e.volumeEnvelope) node("volume") {
                    add("volume-position", pos)
                    add("volume-value", value)
                }
                for ((pos, value) in e.panEnvelope) node("pan") {
                    add("pan-position", pos)
                    add("pan-value", value)
                }
            }
        }
    }
}

object DrumkitFormat {

    /** Lit un drumkit.xml (Hydrogen 0.9 à 2.0). [directory] : dossier du kit. */
    fun parse(xml: String, directory: String = ""): Drumkit {
        val root = XmlParser.parse(xml)
        if (root.localName != "drumkit_info") {
            throw FormatException("Racine inattendue : <${root.localName}> (<drumkit_info> attendu)")
        }
        return fromElement(root, directory)
    }

    internal fun fromElement(root: XmlElement, directory: String): Drumkit {
        val name = root.string("name", "Kit sans nom").trim().ifEmpty { "Kit sans nom" }
        val components = root.child("componentList")?.childrenNamed("drumkitComponent")?.map {
            DrumkitComponent(id = it.int("id", 0), name = it.string("name", "Main"), volume = it.float("volume", 1f))
        }?.takeIf { it.isNotEmpty() } ?: listOf(DrumkitComponent())
        val instruments = root.child("instrumentList")?.childrenNamed("instrument")
            ?.mapNotNull { InstrumentXml.parse(it, name) }
            ?: emptyList()
        return Drumkit(
            name = name,
            author = root.string("author"),
            info = root.string("info"),
            license = root.string("license"),
            image = root.string("image"),
            imageLicense = root.string("imageLicense"),
            components = components,
            instruments = instruments.map { it.copy(drumkitName = name, drumkitPath = directory) },
            directory = directory,
        )
    }

    /** Écrit un drumkit.xml valide pour Hydrogen 1.2 (sans extension). */
    fun write(kit: Drumkit): String {
        val root = XmlElement("drumkit_info")
        root.attributes["xmlns:xsi"] = "http://www.w3.org/2001/XMLSchema-instance"
        root.attributes["xmlns"] = "http://www.hydrogen-music.org/drumkit"
        root.add("name", kit.name)
        root.add("author", kit.author)
        root.add("info", kit.info)
        root.add("license", kit.license)
        root.add("image", kit.image)
        root.add("imageLicense", kit.imageLicense)
        root.node("componentList") {
            for (c in kit.components) node("drumkitComponent") {
                add("id", c.id)
                add("name", c.name)
                add("volume", c.volume)
            }
        }
        root.node("instrumentList") {
            for (inst in kit.instruments) {
                InstrumentXml.write(this, inst.copy(compressor = CompressorSettings(), reverb = ReverbSettings()), false) {
                    val f = it.filename
                    val absolute = f.startsWith("/") || f.startsWith("\\") || (f.length > 2 && f[1] == ':')
                    if (absolute) f.substringAfterLast('/').substringAfterLast('\\') else f
                }
            }
        }
        return XmlWriter.write(root)
    }
}

object PatternXml {

    fun parseNote(e: XmlElement, instrumentIdForType: (String) -> Int?): Note {
        val pan = when {
            e.has("pan") -> e.float("pan", 0f)
            e.has("pan_L") && e.has("pan_R") -> ratioPan(e.float("pan_L", 1f), e.float("pan_R", 1f))
            else -> 0f
        }.coerceIn(-1f, 1f)
        val (key, octave) = NoteKey.parse(e.string("key", "C0"))
        var instrument = e.int("instrument", -1)
        val type = e.string("type")
        if (type.isNotEmpty()) instrumentIdForType(type)?.let { instrument = it }
        return Note(
            position = e.int("position", 0).coerceAtLeast(0),
            instrumentId = instrument,
            velocity = e.float("velocity", 0.8f).coerceIn(0f, 1f),
            pan = pan,
            leadLag = e.float("leadlag", 0f).coerceIn(-1f, 1f),
            pitch = e.float("pitch", 0f),
            key = key,
            octave = octave,
            length = e.int("length", -1),
            noteOff = e.bool("note_off", false),
            probability = e.float("probability", 1f).coerceIn(0f, 1f),
        )
    }

    fun parse(e: XmlElement, instrumentIdForType: (String) -> Int? = { null }): Pattern {
        val name = e.string("name").ifEmpty { e.string("pattern_name", "Pattern") }
        val noteElements = e.child("noteList")?.childrenNamed("note")
            ?: e.child("sequenceList")?.childrenNamed("sequence")
                ?.flatMap { it.child("noteList")?.childrenNamed("note") ?: emptyList() }
            ?: emptyList()
        val category = e.string("category").ifEmpty {
            e.child("tags")?.childrenNamed("tag")?.firstOrNull()?.text ?: ""
        }
        val length = e.int("size", TICKS_PER_BAR).let { if (it <= 0) TICKS_PER_BAR else it }
        return Pattern(
            name = name,
            info = e.string("info"),
            category = category,
            length = length,
            denominator = e.int("denominator", 4).let { if (it <= 0) 4 else it },
            notes = noteElements.map { parseNote(it, instrumentIdForType) }.sortedBy { it.position },
        )
    }

    fun write(parent: XmlElement, pattern: Pattern) {
        parent.node("pattern") {
            add("name", pattern.name)
            add("info", pattern.info)
            add("category", pattern.category)
            add("size", pattern.length)
            add("denominator", pattern.denominator)
            node("noteList") {
                for (n in pattern.notes.sortedBy { it.position }) node("note") {
                    add("position", n.position)
                    add("leadlag", n.leadLag)
                    add("velocity", n.velocity)
                    add("pan", n.pan)
                    add("pitch", n.pitch)
                    add("key", NoteKey.format(n.key, n.octave))
                    add("length", n.length)
                    add("instrument", n.instrumentId)
                    add("note_off", n.noteOff)
                    add("probability", n.probability)
                }
            }
        }
    }
}

/** Fichier .h2pattern : un pattern exporté avec le nom de son kit. */
data class PatternFile(val drumkitName: String, val author: String, val license: String, val pattern: Pattern)

object H2PatternFormat {

    fun parse(xml: String): PatternFile {
        val root = XmlParser.parse(xml)
        if (root.localName != "drumkit_pattern") {
            throw FormatException("Racine inattendue : <${root.localName}> (<drumkit_pattern> attendu)")
        }
        val patternElement = root.child("pattern") ?: throw FormatException("Aucun <pattern> dans le fichier")
        return PatternFile(
            // Hydrogen 0.9 à 1.1 : <pattern_for_drumkit> (le format de la plupart des patterns partagés).
            drumkitName = root.string("drumkit_name").ifBlank { root.string("pattern_for_drumkit") },
            author = root.string("author"),
            license = root.string("license"),
            pattern = PatternXml.parse(patternElement),
        )
    }

    fun write(file: PatternFile): String {
        val root = XmlElement("drumkit_pattern")
        root.attributes["xmlns:xsi"] = "http://www.w3.org/2001/XMLSchema-instance"
        root.attributes["xmlns"] = "http://www.hydrogen-music.org/drumkit_pattern"
        root.add("drumkit_name", file.drumkitName)
        root.add("author", file.author)
        root.add("license", file.license)
        PatternXml.write(root, file.pattern)
        return XmlWriter.write(root)
    }
}

object H2SongFormat {

    private val PAN_LAWS = setOf(
        "RATIO_STRAIGHT_POLYGONAL", "RATIO_CONST_POWER", "RATIO_CONST_SUM", "LINEAR_STRAIGHT_POLYGONAL",
        "LINEAR_CONST_POWER", "LINEAR_CONST_SUM", "POLAR_STRAIGHT_POLYGONAL", "POLAR_CONST_POWER",
        "POLAR_CONST_SUM", "QUADRATIC_STRAIGHT_POLYGONAL", "QUADRATIC_CONST_POWER", "QUADRATIC_CONST_SUM",
        "LINEAR_CONST_K_NORM", "POLAR_CONST_K_NORM", "RATIO_CONST_K_NORM", "QUADRATIC_CONST_K_NORM",
    )

    /** Lit un .h2song (Hydrogen 0.9 à 2.0). */
    fun parse(xml: String): Song {
        val root = XmlParser.parse(xml)
        if (root.localName != "song") throw FormatException("Racine inattendue : <${root.localName}> (<song> attendu)")

        // Hydrogen 2.0 : le kit complet est inclus dans la chanson.
        val embeddedKit = root.child("drumkit_info")?.let { DrumkitFormat.fromElement(it, "") }
        val instruments: List<Instrument>
        val components: List<DrumkitComponent>
        if (root.has("formatVersion") && embeddedKit != null) {
            instruments = embeddedKit.instruments.map { it.copy(drumkitPath = "") }
            components = embeddedKit.components
        } else {
            components = root.child("componentList")?.childrenNamed("drumkitComponent")?.map {
                DrumkitComponent(id = it.int("id", 0), name = it.string("name", "Main"), volume = it.float("volume", 1f))
            }?.takeIf { it.isNotEmpty() } ?: listOf(DrumkitComponent())
            instruments = root.child("instrumentList")?.childrenNamed("instrument")
                ?.mapNotNull { InstrumentXml.parse(it) } ?: emptyList()
        }

        val typeToId: (String) -> Int? = { type -> instruments.firstOrNull { it.type == type }?.id }
        val patterns = uniqueNames(
            root.child("patternList")?.childrenNamed("pattern")?.map { PatternXml.parse(it, typeToId) } ?: emptyList(),
        )
        val nameToIndex = patterns.withIndex().associate { it.value.name to it.index }

        val sequenceNode = root.child("patternSequence")
        val sequence: List<List<Int>> = when {
            sequenceNode == null -> emptyList()
            sequenceNode.childrenNamed("group").isNotEmpty() -> sequenceNode.childrenNamed("group").map { group ->
                group.childrenNamed("patternID").mapNotNull { nameToIndex[it.text.trim()] }.distinct()
            }
            else -> sequenceNode.childrenNamed("patternID").mapNotNull { id ->
                // Ancien format : une colonne par patternID.
                val name = id.text.trim().ifEmpty { id.children.firstOrNull()?.text?.trim() ?: "" }
                nameToIndex[name]?.let { listOf(it) }
            }
        }

        val virtualPatterns = root.child("virtualPatternList")?.childrenNamed("pattern")?.associate { p ->
            p.string("name") to p.childrenNamed("virtual").map { it.text.trim() }
        }?.filterKeys { it.isNotEmpty() } ?: emptyMap()

        val tempoMarkers = root.child("BPMTimeLine")?.childrenNamed("newBPM")?.map {
            TempoMarker(column = it.int("BAR", 0), bpm = it.float("BPM", 120f).coerceIn(10f, 400f))
        }?.sortedBy { it.column } ?: emptyList()
        val tags = root.child("timeLineTag")?.childrenNamed("newTAG")?.map {
            TimelineTag(column = it.int("BAR", 0), tag = it.string("TAG"))
        } ?: emptyList()
        val automation = root.child("automationPaths")?.childrenNamed("path")
            ?.firstOrNull { (it.attributes["adjust"] ?: "velocity") == "velocity" }
            ?.childrenNamed("point")?.mapNotNull { p ->
                val x = p.attributes["x"]?.toFloatOrNull()
                val y = p.attributes["y"]?.toFloatOrNull()
                if (x != null && y != null) x to y else null
            } ?: emptyList()

        val playbackTrack = root.child("playbackTrack")
        val ext = root.child("hydrogenoid")
        val panLaw = root.string("pan_law_type", "RATIO_STRAIGHT_POLYGONAL").trim()

        return Song(
            name = root.string("name", "Sans titre").ifBlank { "Sans titre" },
            author = root.string("author"),
            notes = root.string("notes"),
            license = root.string("license"),
            bpm = root.float("bpm", 120f).coerceIn(10f, 400f),
            volume = root.float("volume", 0.5f).coerceIn(0f, 2f),
            metronomeVolume = root.float("metronomeVolume", 0.5f).coerceIn(0f, 1.5f),
            isMuted = root.bool("isMuted", false),
            loopEnabled = root.bool("loopEnabled", false),
            patternModeKind = if (root.bool("patternModeMode", true)) PatternModeKind.SELECTED else PatternModeKind.STACKED,
            mode = if (root.string("mode", "pattern").trim() == "song") PlaybackMode.SONG else PlaybackMode.PATTERN,
            humanizeTime = root.float("humanize_time", 0f).coerceIn(0f, 1f),
            humanizeVelocity = root.float("humanize_velocity", 0f).coerceIn(0f, 1f),
            swingFactor = root.float("swing_factor", 0f).coerceIn(0f, 1f),
            panLawType = if (panLaw in PAN_LAWS) panLaw else "RATIO_STRAIGHT_POLYGONAL",
            panLawKNorm = root.float("pan_law_k_norm", 1.33333f).let { if (it <= 0f) 1.33333f else it },
            isTimelineActivated = root.bool("isTimelineActivated", tempoMarkers.isNotEmpty()),
            isPatternEditorLocked = root.bool("isPatternEditorLocked", false),
            actionMode = root.int("action_mode", 0),
            playbackTrackFilename = playbackTrack?.child("instrument")?.child("instrumentComponent")
                ?.child("layer")?.string("filename") ?: root.string("playbackTrackFilename"),
            playbackTrackEnabled = root.bool("playbackTrackEnabled", false),
            playbackTrackVolume = root.float("playbackTrackVolume", 0f),
            lastLoadedDrumkitPath = root.string("last_loaded_drumkit").ifEmpty { root.string("lastLoadedDrumkitPath") },
            lastLoadedDrumkitName = root.string("last_loaded_drumkit_name").ifEmpty { embeddedKit?.name ?: "" },
            components = components,
            instruments = instruments,
            patterns = patterns,
            virtualPatterns = virtualPatterns,
            sequence = sequence,
            tempoMarkers = tempoMarkers,
            tags = tags,
            velocityAutomation = automation,
            masterLimiter = ext?.bool("masterLimiter", true) ?: true,
            ladspaXml = root.child("ladspa")?.let { XmlWriter.write(it, declaration = false) } ?: "",
        )
    }

    /** Hydrogen identifie les patterns par leur nom : on garantit leur unicité. */
    private fun uniqueNames(patterns: List<Pattern>): List<Pattern> {
        val seen = mutableSetOf<String>()
        return patterns.map { p ->
            var name = p.name.ifBlank { "Pattern" }
            var i = 2
            while (!seen.add(name)) name = "${p.name} ($i)".also { i++ }
            if (name == p.name) p else p.copy(name = name)
        }
    }

    /**
     * Écrit la chanson au format Hydrogen 1.2.7 (Song::writeTo).
     * [layerName] : nom du fichier à écrire pour chaque couche (relatif au kit ou absolu).
     */
    fun write(song: Song, layerName: (Instrument, Layer) -> String = { _, l -> l.filename }): String {
        val root = XmlElement("song")
        root.add("version", HYDROGEN_FORMAT_VERSION)
        root.add("bpm", song.bpm)
        root.add("volume", song.volume)
        root.add("isMuted", song.isMuted)
        root.add("metronomeVolume", song.metronomeVolume)
        root.add("name", song.name)
        root.add("author", song.author)
        root.add("notes", song.notes)
        root.add("license", song.license)
        root.add("loopEnabled", song.loopEnabled)
        root.add("patternModeMode", song.patternModeKind == PatternModeKind.SELECTED)
        root.add("playbackTrackFilename", song.playbackTrackFilename)
        root.add("playbackTrackEnabled", song.playbackTrackEnabled)
        root.add("playbackTrackVolume", song.playbackTrackVolume)
        root.add("action_mode", song.actionMode)
        root.add("isPatternEditorLocked", song.isPatternEditorLocked)
        root.add("isTimelineActivated", song.isTimelineActivated)
        root.add("mode", if (song.mode == PlaybackMode.SONG) "song" else "pattern")
        root.add("pan_law_type", song.panLawType)
        root.add("pan_law_k_norm", song.panLawKNorm)
        root.add("humanize_time", song.humanizeTime)
        root.add("humanize_velocity", song.humanizeVelocity)
        root.add("swing_factor", song.swingFactor)
        root.add("last_loaded_drumkit", song.lastLoadedDrumkitPath)
        root.add("last_loaded_drumkit_name", song.lastLoadedDrumkitName)
        root.node("componentList") {
            for (c in song.components) node("drumkitComponent") {
                add("id", c.id)
                add("name", c.name)
                add("volume", c.volume)
            }
        }
        root.node("instrumentList") {
            for (inst in song.instruments) InstrumentXml.write(this, inst, true) { layerName(inst, it) }
        }
        root.node("patternList") {
            for (p in song.patterns) PatternXml.write(this, p)
        }
        root.node("virtualPatternList") {
            for ((name, virtuals) in song.virtualPatterns) {
                if (virtuals.isEmpty()) continue
                node("pattern") {
                    add("name", name)
                    for (v in virtuals) add("virtual", v)
                }
            }
        }
        root.node("patternSequence") {
            for (column in song.sequence) node("group") {
                for (index in column) song.patterns.getOrNull(index)?.let { add("patternID", it.name) }
            }
        }
        if (song.ladspaXml.isNotBlank()) {
            root.children += XmlParser.parse(song.ladspaXml)
        } else {
            root.node("ladspa") {
                repeat(4) {
                    node("fx") {
                        add("name", "no plugin")
                        add("filename", "-")
                        add("enabled", false)
                        add("volume", "0.0")
                    }
                }
            }
        }
        root.node("BPMTimeLine") {
            for (m in song.tempoMarkers) node("newBPM") {
                add("BAR", m.column)
                add("BPM", m.bpm)
            }
        }
        root.node("timeLineTag") {
            for (t in song.tags) node("newTAG") {
                add("BAR", t.column)
                add("TAG", t.tag)
            }
        }
        root.node("automationPaths") {
            node("path") {
                attributes["adjust"] = "velocity"
                for ((x, y) in song.velocityAutomation) node("point") {
                    attributes["x"] = XmlElement.formatFloat(x)
                    attributes["y"] = XmlElement.formatFloat(y)
                }
            }
        }
        root.node("hydrogenoid") {
            add("masterLimiter", song.masterLimiter)
        }
        return XmlWriter.write(root)
    }
}
