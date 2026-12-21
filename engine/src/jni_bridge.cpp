// Hydrogenoid audio engine — JNI bindings for org.hydrogenoid.core.engine.NativeBridge.
// The same bindings are used by the Android app and by the desktop app.
// Copyright (C) 2026 Hydrogenoid contributors. GPL-2.0-or-later.
#include <jni.h>

#include <algorithm>
#include <cmath>
#include <memory>
#include <string>
#include <vector>

#include <set>

#include "audio_device.h"
#include "engine.h"
#include "log.h"

using namespace h2;

namespace {

struct Handle {
    std::unique_ptr<Engine> engine;
    std::unique_ptr<AudioDevice> device;
    int bufferFrames = 0;
    std::string outputDevice;   // PC : nom du périphérique choisi ("" = celui du système)
};

struct KitBuilder {
    std::shared_ptr<Kit> kit = std::make_shared<Kit>();
    SampleCache* cache = nullptr;
};

struct SongBuilder {
    std::shared_ptr<Song> song = std::make_shared<Song>();
};

Handle* H(jlong h) { return reinterpret_cast<Handle*>(h); }

// UTF-8 -> Java string. NewStringUTF expects "modified UTF-8" and aborts (CheckJNI)
// on 4-byte sequences such as emoji in file or device names: decode by hand.
jstring javaString(JNIEnv* env, const std::string& utf8) {
    std::u16string out;
    out.reserve(utf8.size());
    const size_t n = utf8.size();
    size_t i = 0;
    while (i < n) {
        const unsigned char c = static_cast<unsigned char>(utf8[i]);
        uint32_t cp = 0xFFFD;
        size_t len = 1;
        if (c < 0x80) {
            cp = c;
        } else if ((c >> 5) == 0x6 && i + 1 < n) {
            cp = ((c & 0x1Fu) << 6) | (static_cast<unsigned char>(utf8[i + 1]) & 0x3Fu);
            len = 2;
        } else if ((c >> 4) == 0xE && i + 2 < n) {
            cp = ((c & 0x0Fu) << 12) | ((static_cast<unsigned char>(utf8[i + 1]) & 0x3Fu) << 6) |
                 (static_cast<unsigned char>(utf8[i + 2]) & 0x3Fu);
            len = 3;
        } else if ((c >> 3) == 0x1E && i + 3 < n) {
            cp = ((c & 0x07u) << 18) | ((static_cast<unsigned char>(utf8[i + 1]) & 0x3Fu) << 12) |
                 ((static_cast<unsigned char>(utf8[i + 2]) & 0x3Fu) << 6) | (static_cast<unsigned char>(utf8[i + 3]) & 0x3Fu);
            len = 4;
        }
        if (cp >= 0x10000 && cp <= 0x10FFFF) {
            cp -= 0x10000;
            out.push_back(static_cast<char16_t>(0xD800 + (cp >> 10)));
            out.push_back(static_cast<char16_t>(0xDC00 + (cp & 0x3FF)));
        } else {
            out.push_back(static_cast<char16_t>(cp > 0xFFFF ? 0xFFFD : cp));
        }
        i += len;
    }
    return env->NewString(reinterpret_cast<const jchar*>(out.data()), static_cast<jsize>(out.size()));
}

const char* loadErrorText(SampleLoadError e) {
    switch (e) {
    case SampleLoadError::NotFound: return "fichier introuvable";
    case SampleLoadError::UnsupportedFormat: return "format non pris en charge";
    case SampleLoadError::DecodeFailed: return "décodage impossible";
    default: return "erreur";
    }
}

std::string toString(JNIEnv* env, jstring s) {
    if (s == nullptr) return {};
    const char* chars = env->GetStringUTFChars(s, nullptr);
    std::string out = chars != nullptr ? chars : "";
    if (chars != nullptr) env->ReleaseStringUTFChars(s, chars);
    return out;
}

template <typename T, typename JArray, typename Getter, typename Releaser>
std::vector<T> copyArray(JNIEnv* env, JArray array, Getter get, Releaser release) {
    std::vector<T> out;
    if (array == nullptr) return out;
    const jsize n = env->GetArrayLength(array);
    auto* data = (env->*get)(array, nullptr);
    out.assign(data, data + n);
    (env->*release)(array, data, JNI_ABORT);
    return out;
}

std::vector<jint> ints(JNIEnv* env, jintArray a) {
    return copyArray<jint>(env, a, &JNIEnv::GetIntArrayElements, &JNIEnv::ReleaseIntArrayElements);
}
std::vector<jfloat> floats(JNIEnv* env, jfloatArray a) {
    return copyArray<jfloat>(env, a, &JNIEnv::GetFloatArrayElements, &JNIEnv::ReleaseFloatArrayElements);
}
std::vector<jboolean> bools(JNIEnv* env, jbooleanArray a) {
    return copyArray<jboolean>(env, a, &JNIEnv::GetBooleanArrayElements, &JNIEnv::ReleaseBooleanArrayElements);
}

float at(const std::vector<jfloat>& v, size_t i, float def) { return i < v.size() ? v[i] : def; }
int at(const std::vector<jint>& v, size_t i, int def) { return i < v.size() ? v[i] : def; }

// Layout shared with NativeBridge.kt (InstrumentParams/compressor/reverb packing).
InstrumentParams unpackParams(const std::vector<jint>& iv, const std::vector<jfloat>& fv, size_t io, size_t fo) {
    InstrumentParams p;
    p.applyVelocity = at(iv, io + 0, 1) != 0;
    p.filterActive = at(iv, io + 1, 0) != 0;
    p.muteGroup = at(iv, io + 2, -1);
    p.stopNote = at(iv, io + 3, 0) != 0;
    p.selection = static_cast<SampleSelection>(at(iv, io + 4, 0));
    p.midiNote = at(iv, io + 5, 36);
    p.gain = at(fv, fo + 0, 1.0f);
    p.pitchOffset = at(fv, fo + 1, 0.0f);
    p.randomPitchFactor = at(fv, fo + 2, 0.0f);
    p.filterCutoff = at(fv, fo + 3, 1.0f);
    p.filterResonance = at(fv, fo + 4, 0.0f);
    p.attack = at(fv, fo + 5, 0.0f);
    p.decay = at(fv, fo + 6, 0.0f);
    p.sustain = at(fv, fo + 7, 1.0f);
    p.release = at(fv, fo + 8, 1000.0f);
    return p;
}

CompressorParams unpackCompressor(bool enabled, const std::vector<jfloat>& fv, size_t o) {
    CompressorParams c;
    c.enabled = enabled;
    c.thresholdDb = at(fv, o + 0, -18.0f);
    c.ratio = at(fv, o + 1, 4.0f);
    c.attackMs = at(fv, o + 2, 10.0f);
    c.releaseMs = at(fv, o + 3, 120.0f);
    c.kneeDb = at(fv, o + 4, 6.0f);
    c.makeupDb = at(fv, o + 5, 0.0f);
    return c;
}

ReverbParams unpackReverb(bool enabled, const std::vector<jfloat>& fv, size_t o) {
    ReverbParams r;
    r.enabled = enabled;
    r.roomSize = at(fv, o + 0, 0.5f);
    r.damping = at(fv, o + 1, 0.5f);
    r.wet = at(fv, o + 2, 0.25f);
    r.dry = at(fv, o + 3, 1.0f);
    r.width = at(fv, o + 4, 1.0f);
    r.preDelayMs = at(fv, o + 5, 0.0f);
    return r;
}

} // namespace

#define JNI_FN(ret, name) extern "C" JNIEXPORT ret JNICALL Java_org_hydrogenoid_core_engine_NativeBridge_##name

JNI_FN(jint, nVersion)(JNIEnv*, jclass) { return 10; }

JNI_FN(jlong, nCreate)(JNIEnv*, jclass, jint sampleRate, jint bufferFrames) {
    auto* h = new Handle();
    h->engine = std::make_unique<Engine>(sampleRate);
    h->bufferFrames = bufferFrames;
    H2_LOGI("moteur", "Moteur créé : %d Hz, tampon demandé %d trames%s", h->engine->sampleRate(), bufferFrames,
            bufferFrames <= 0 ? " (automatique)" : "");
    return reinterpret_cast<jlong>(h);
}

JNI_FN(void, nDestroy)(JNIEnv*, jclass, jlong handle) {
    Handle* h = H(handle);
    if (h == nullptr) return;
    if (h->device) h->device->stop();
    h->device.reset();
    h->engine.reset();
    delete h;
}

JNI_FN(jboolean, nStartAudio)(JNIEnv*, jclass, jlong handle) {
    Handle* h = H(handle);
    if (!h->device) {
        h->device = createAudioDevice(h->engine.get(), h->bufferFrames);
        if (!h->outputDevice.empty()) h->device->setOutputDevice(h->outputDevice);
    }
    return h->device->start() ? JNI_TRUE : JNI_FALSE;
}

JNI_FN(void, nStopAudio)(JNIEnv*, jclass, jlong handle) {
    Handle* h = H(handle);
    if (h->device) h->device->stop();
}

JNI_FN(jstring, nAudioDescription)(JNIEnv* env, jclass, jlong handle) {
    Handle* h = H(handle);
    const std::string d = h->device ? h->device->description() : std::string("aucune sortie audio");
    return javaString(env, d);
}

JNI_FN(jint, nSampleRate)(JNIEnv*, jclass, jlong handle) { return H(handle)->engine->sampleRate(); }

JNI_FN(jfloat, nCpuLoad)(JNIEnv*, jclass, jlong handle) { return H(handle)->engine->cpuLoad(); }

JNI_FN(void, nCollect)(JNIEnv*, jclass, jlong handle) { H(handle)->engine->collectGarbage(); }

// ---- Kit ------------------------------------------------------------------

JNI_FN(jlong, nKitBegin)(JNIEnv*, jclass, jlong handle) {
    auto* b = new KitBuilder();
    b->cache = &H(handle)->engine->sampleCache();
    return reinterpret_cast<jlong>(b);
}

// ints: [muted, soloed, compEnabled, revEnabled, <6 params ints>]
// floats: [volume, pan, <9 params floats>, <6 compressor>, <6 reverb>]
JNI_FN(jint, nKitAddInstrument)(JNIEnv* env, jclass, jlong builder, jint id, jstring name, jintArray intArgs,
                                jfloatArray floatArgs) {
    auto* b = reinterpret_cast<KitBuilder*>(builder);
    if (static_cast<int>(b->kit->instruments.size()) >= kMaxInstruments) return -1;
    const auto iv = ints(env, intArgs);
    const auto fv = floats(env, floatArgs);
    KitInstrument ki;
    ki.id = id;
    ki.name = toString(env, name);
    ki.mix.muted = at(iv, 0, 0) != 0;
    ki.mix.soloed = at(iv, 1, 0) != 0;
    ki.mix.volume = at(fv, 0, 1.0f);
    ki.mix.pan = at(fv, 1, 0.0f);
    ki.params = unpackParams(iv, fv, 4, 2);
    ki.compressor = unpackCompressor(at(iv, 2, 0) != 0, fv, 11);
    ki.reverb = unpackReverb(at(iv, 3, 0) != 0, fv, 17);
    b->kit->instruments.push_back(std::move(ki));
    return static_cast<jint>(b->kit->instruments.size() - 1);
}

// Returns 0 when the sample is loaded, else a SampleLoadError code. The layer is
// kept (silent) even when the sample is missing, as Hydrogen does.
JNI_FN(jint, nKitAddLayer)(JNIEnv* env, jclass, jlong builder, jint instrument, jint component,
                           jfloat componentGain, jfloat minVelocity, jfloat maxVelocity, jfloat gain, jfloat pitch,
                           jstring path) {
    auto* b = reinterpret_cast<KitBuilder*>(builder);
    if (instrument < 0 || instrument >= static_cast<int>(b->kit->instruments.size())) return -1;
    if (component < 0 || component >= kMaxComponents) return -1;
    KitInstrument& ki = b->kit->instruments[instrument];
    while (static_cast<int>(ki.components.size()) <= component) ki.components.emplace_back();
    Component& comp = ki.components[component];
    comp.gain = componentGain;
    if (static_cast<int>(comp.layers.size()) >= kMaxLayers) return -1;
    SampleLoadError error = SampleLoadError::None;
    Layer layer;
    const std::string file = toString(env, path);
    layer.sample = b->cache->get(file, &error);
    if (error != SampleLoadError::None) {
        H2_LOGW("kit", "Échantillon ignoré (%s) : %s", loadErrorText(error), file.c_str());
    }
    layer.minVelocity = minVelocity;
    layer.maxVelocity = maxVelocity;
    layer.gain = gain;
    layer.pitch = pitch;
    comp.layers.push_back(std::move(layer));
    return static_cast<jint>(error);
}

// Waveform overview of a sample file for the sample editor, after the edits when given:
// [frames, sampleRate, min0, max0, min1, max1, ...] of the mono mix, or null if unreadable.
JNI_FN(jfloatArray, nSampleOverview)(JNIEnv* env, jclass, jstring path, jint buckets, jintArray loops,
                                     jintArray volume, jintArray pan) {
    SampleLoadError error = SampleLoadError::None;
    std::shared_ptr<Sample> sample = loadSampleFile(toString(env, path), &error);
    if (sample == nullptr || sample->frames <= 0) return nullptr;
    const auto lv = ints(env, loops);
    if (!lv.empty()) {
        SampleEdits e;
        e.mode = at(lv, 0, 0);
        e.startFrame = at(lv, 1, 0);
        e.loopFrame = at(lv, 2, 0);
        e.endFrame = at(lv, 3, 0);
        e.loops = at(lv, 4, 0);
        const auto vv = ints(env, volume);
        for (size_t k = 0; k + 1 < vv.size(); k += 2) e.volume.emplace_back(vv[k], vv[k + 1]);
        const auto pv = ints(env, pan);
        for (size_t k = 0; k + 1 < pv.size(); k += 2) e.pan.emplace_back(pv[k], pv[k + 1]);
        std::string warning;
        if (auto edited = applySampleEdits(*sample, e, &warning)) sample = std::move(edited);
    }
    const int n = std::max(1, std::min(4096, static_cast<int>(buckets)));
    const std::vector<float> l = sample->channel(0);
    const std::vector<float> r = sample->channel(1);
    std::vector<jfloat> out(2 + 2 * static_cast<size_t>(n), 0.0f);
    out[0] = static_cast<jfloat>(sample->frames);
    out[1] = static_cast<jfloat>(sample->sampleRate);
    for (int b = 0; b < n; ++b) {
        const long long from = static_cast<long long>(b) * sample->frames / n;
        const long long to = std::max(from + 1, static_cast<long long>(b + 1) * sample->frames / n);
        float lo = 0.0f, hi = 0.0f;
        for (long long i = from; i < to && i < sample->frames; ++i) {
            const float v = 0.5f * (l[static_cast<size_t>(i)] + r[static_cast<size_t>(i)]);
            lo = std::min(lo, v);
            hi = std::max(hi, v);
        }
        out[2 + 2 * static_cast<size_t>(b)] = lo;
        out[3 + 2 * static_cast<size_t>(b)] = hi;
    }
    jfloatArray result = env->NewFloatArray(static_cast<jsize>(out.size()));
    env->SetFloatArrayRegion(result, 0, static_cast<jsize>(out.size()), out.data());
    return result;
}

// Sample editor settings of the layer just added (Hydrogen <ismodified>): loops [mode, start,
// loop, end, count], then volume and pan envelopes as (position, value) pairs.
JNI_FN(void, nKitLayerEdits)(JNIEnv* env, jclass, jlong builder, jint instrument, jint component,
                             jintArray loops, jintArray volume, jintArray pan) {
    auto* b = reinterpret_cast<KitBuilder*>(builder);
    if (instrument < 0 || instrument >= static_cast<int>(b->kit->instruments.size())) return;
    KitInstrument& ki = b->kit->instruments[instrument];
    if (component < 0 || component >= static_cast<int>(ki.components.size())) return;
    Component& comp = ki.components[component];
    if (comp.layers.empty() || comp.layers.back().sample == nullptr) return;
    const auto lv = ints(env, loops);
    SampleEdits e;
    e.mode = at(lv, 0, 0);
    e.startFrame = at(lv, 1, 0);
    e.loopFrame = at(lv, 2, 0);
    e.endFrame = at(lv, 3, 0);
    e.loops = at(lv, 4, 0);
    const auto vv = ints(env, volume);
    for (size_t k = 0; k + 1 < vv.size(); k += 2) e.volume.emplace_back(vv[k], vv[k + 1]);
    const auto pv = ints(env, pan);
    for (size_t k = 0; k + 1 < pv.size(); k += 2) e.pan.emplace_back(pv[k], pv[k + 1]);
    std::string warning;
    Layer& layer = comp.layers.back();
    auto edited = applySampleEdits(*layer.sample, e, &warning);
    if (!warning.empty()) {
        H2_LOGW("kit", "Boucles de l'échantillon ignorées pour « %s » : %s", ki.name.c_str(), warning.c_str());
    }
    if (edited != nullptr) {
        H2_LOGI("kit", "Échantillon édité dans Hydrogen pour « %s » : %d trames (boucles %d, enveloppes %d/%d points)",
                ki.name.c_str(), edited->frames, e.loops, static_cast<int>(e.volume.size()), static_cast<int>(e.pan.size()));
        layer.sample = std::move(edited);
    }
}

JNI_FN(void, nKitCommit)(JNIEnv*, jclass, jlong handle, jlong builder) {
    auto* b = reinterpret_cast<KitBuilder*>(builder);
    // Summary for the session log: decoded samples and the memory they use.
    std::set<const Sample*> unique;
    int layers = 0, silent = 0;
    double bytes = 0.0;
    for (const auto& inst : b->kit->instruments) {
        for (const auto& comp : inst.components) {
            for (const auto& layer : comp.layers) {
                ++layers;
                if (layer.sample == nullptr) {
                    ++silent;
                } else if (unique.insert(layer.sample.get()).second) {
                    bytes += static_cast<double>(layer.sample->bytes());
                }
            }
        }
    }
    H2_LOGI("kit", "Kit transmis au moteur : %d instruments, %d couches, %d échantillons décodés (%.1f Mo)%s",
            static_cast<int>(b->kit->instruments.size()), layers, static_cast<int>(unique.size()), bytes / 1048576.0,
            silent > 0 ? ", couches muettes : voir avertissements" : "");
    H(handle)->engine->commitKit(b->kit);
    delete b;
}

JNI_FN(void, nKitDiscard)(JNIEnv*, jclass, jlong builder) { delete reinterpret_cast<KitBuilder*>(builder); }

// ---- Song ---------------------------------------------------------------------

JNI_FN(jlong, nSongBegin)(JNIEnv*, jclass) { return reinterpret_cast<jlong>(new SongBuilder()); }

JNI_FN(void, nSongSetGlobals)(JNIEnv*, jclass, jlong builder, jfloat bpm, jfloat swing, jfloat humanizeTime,
                              jfloat humanizeVelocity, jboolean timeline) {
    auto* b = reinterpret_cast<SongBuilder*>(builder);
    b->song->bpm = clampv(static_cast<float>(bpm), 10.0f, 400.0f);
    b->song->swing = swing;
    b->song->humanizeTime = humanizeTime;
    b->song->humanizeVelocity = humanizeVelocity;
    b->song->timelineEnabled = timeline == JNI_TRUE;
}

JNI_FN(jint, nSongAddPattern)(JNIEnv* env, jclass, jlong builder, jint length, jint denominator,
                              jintArray positions, jintArray instruments, jfloatArray velocities, jfloatArray pans,
                              jfloatArray leadLags, jfloatArray pitches, jfloatArray probabilities,
                              jintArray lengths, jbooleanArray noteOffs) {
    auto* b = reinterpret_cast<SongBuilder*>(builder);
    SongPattern p;
    p.length = std::max(1, static_cast<int>(length));
    p.denominator = denominator;
    const auto pos = ints(env, positions);
    const auto ins = ints(env, instruments);
    const auto vel = floats(env, velocities);
    const auto pan = floats(env, pans);
    const auto ll = floats(env, leadLags);
    const auto pit = floats(env, pitches);
    const auto prob = floats(env, probabilities);
    const auto len = ints(env, lengths);
    const auto off = bools(env, noteOffs);
    p.notes.reserve(pos.size());
    for (size_t k = 0; k < pos.size(); ++k) {
        SongNote n;
        n.position = pos[k];
        n.instrument = at(ins, k, 0);
        n.velocity = at(vel, k, 0.8f);
        n.pan = at(pan, k, 0.0f);
        n.leadLag = at(ll, k, 0.0f);
        n.pitch = at(pit, k, 0.0f);
        n.probability = at(prob, k, 1.0f);
        n.length = at(len, k, -1);
        n.noteOff = k < off.size() && off[k] == JNI_TRUE;
        p.notes.push_back(n);
    }
    b->song->patterns.push_back(std::move(p));
    return static_cast<jint>(b->song->patterns.size() - 1);
}

JNI_FN(void, nSongSetVelocityAutomation)(JNIEnv* env, jclass, jlong builder, jfloatArray xs, jfloatArray ys) {
    auto* b = reinterpret_cast<SongBuilder*>(builder);
    const auto x = floats(env, xs);
    const auto y = floats(env, ys);
    std::vector<std::pair<float, float>> points;
    for (size_t k = 0; k < std::min(x.size(), y.size()); ++k) {
        if (std::isfinite(x[k]) && std::isfinite(y[k])) points.emplace_back(x[k], y[k]);
    }
    b->song->setVelocityAutomation(points);
}

JNI_FN(void, nSongAddColumn)(JNIEnv* env, jclass, jlong builder, jintArray patterns, jfloat bpm) {
    auto* b = reinterpret_cast<SongBuilder*>(builder);
    SongColumn c;
    const auto pv = ints(env, patterns);
    c.patterns.assign(pv.begin(), pv.end());
    c.bpm = bpm;
    b->song->columns.push_back(std::move(c));
}

JNI_FN(void, nSongCommit)(JNIEnv*, jclass, jlong handle, jlong builder) {
    auto* b = reinterpret_cast<SongBuilder*>(builder);
    H(handle)->engine->commitSong(b->song);
    delete b;
}

JNI_FN(void, nSongDiscard)(JNIEnv*, jclass, jlong builder) { delete reinterpret_cast<SongBuilder*>(builder); }

// ---- Transport ---------------------------------------------------------------------

JNI_FN(void, nPlay)(JNIEnv*, jclass, jlong handle, jint countInBars) { H(handle)->engine->play(countInBars); }
JNI_FN(void, nStop)(JNIEnv*, jclass, jlong handle, jboolean rewind) { H(handle)->engine->stop(rewind == JNI_TRUE); }
JNI_FN(void, nLocate)(JNIEnv*, jclass, jlong handle, jlong tick) { H(handle)->engine->locate(tick); }
JNI_FN(void, nSetMode)(JNIEnv*, jclass, jlong handle, jint mode) {
    H(handle)->engine->setMode(static_cast<PlaybackMode>(mode));
}
JNI_FN(void, nSetBpm)(JNIEnv*, jclass, jlong handle, jfloat bpm) { H(handle)->engine->setBpm(bpm); }
JNI_FN(void, nSetLoop)(JNIEnv*, jclass, jlong handle, jboolean loop) { H(handle)->engine->setLoop(loop == JNI_TRUE); }
JNI_FN(void, nSetPatternSelection)(JNIEnv* env, jclass, jlong handle, jintArray patterns, jboolean immediate) {
    const auto pv = ints(env, patterns);
    H(handle)->engine->setPatternSelection(std::vector<int>(pv.begin(), pv.end()), immediate == JNI_TRUE);
}
JNI_FN(void, nSetMetronome)(JNIEnv*, jclass, jlong handle, jboolean enabled, jfloat volume) {
    H(handle)->engine->setMetronome(enabled == JNI_TRUE, volume);
}
JNI_FN(void, nSetGroove)(JNIEnv*, jclass, jlong handle, jfloat swing, jfloat humanizeTime, jfloat humanizeVelocity) {
    H(handle)->engine->setGroove(swing, humanizeTime, humanizeVelocity);
}

// out: [playing, mode, tick, column, tickInColumn, bpm, cycleLength, clockLocked, countInBeats]
JNI_FN(void, nTransport)(JNIEnv* env, jclass, jlong handle, jdoubleArray out) {
    const TransportInfo t = H(handle)->engine->transport();
    const jdouble values[9] = {t.playing ? 1.0 : 0.0, static_cast<double>(t.mode), t.tick,
                               static_cast<double>(t.column), t.tickInColumn, static_cast<double>(t.bpm),
                               static_cast<double>(t.cycleLength), t.clockLocked ? 1.0 : 0.0,
                               static_cast<double>(t.countInBeats)};
    env->SetDoubleArrayRegion(out, 0, std::min<jsize>(9, env->GetArrayLength(out)), values);
}

// ---- Mixer ---------------------------------------------------------------------------

JNI_FN(void, nSetMix)(JNIEnv*, jclass, jlong handle, jint instrument, jfloat volume, jfloat pan, jboolean muted,
                      jboolean soloed) {
    MixParams m;
    m.volume = volume;
    m.pan = pan;
    m.muted = muted == JNI_TRUE;
    m.soloed = soloed == JNI_TRUE;
    H(handle)->engine->setMix(instrument, m);
}

JNI_FN(void, nSetCompressor)(JNIEnv* env, jclass, jlong handle, jint instrument, jboolean enabled, jfloatArray values) {
    H(handle)->engine->setCompressor(instrument, unpackCompressor(enabled == JNI_TRUE, floats(env, values), 0));
}

JNI_FN(void, nSetReverb)(JNIEnv* env, jclass, jlong handle, jint instrument, jboolean enabled, jfloatArray values) {
    H(handle)->engine->setReverb(instrument, unpackReverb(enabled == JNI_TRUE, floats(env, values), 0));
}

JNI_FN(void, nSetInstrumentParams)(JNIEnv* env, jclass, jlong handle, jint instrument, jintArray intArgs,
                                   jfloatArray floatArgs) {
    H(handle)->engine->setInstrumentParams(instrument, unpackParams(ints(env, intArgs), floats(env, floatArgs), 0, 0));
}

JNI_FN(void, nSetMaster)(JNIEnv*, jclass, jlong handle, jfloat volume, jboolean limiter) {
    H(handle)->engine->setMaster(volume, limiter == JNI_TRUE);
}

// out: per instrument [peakL, peakR, gainReductionDb], then master [L, R].
JNI_FN(jint, nMeters)(JNIEnv* env, jclass, jlong handle, jfloatArray out, jint maxInstruments) {
    const jsize capacity = env->GetArrayLength(out);
    const int n = std::max(0, std::min<int>(maxInstruments, (capacity - 2) / 3));
    std::vector<float> values(static_cast<size_t>(n) * 3 + 2, 0.0f);
    H(handle)->engine->readMeters(values.data(), n);
    env->SetFloatArrayRegion(out, 0, static_cast<jsize>(values.size()), values.data());
    return n;
}

// ---- Live input ----------------------------------------------------------------------

JNI_FN(void, nTrigger)(JNIEnv*, jclass, jlong handle, jint instrument, jfloat velocity) {
    H(handle)->engine->trigger(instrument, velocity);
}

JNI_FN(void, nMidi)(JNIEnv*, jclass, jlong handle, jint status, jint data1, jint data2, jlong timestampNs) {
    H(handle)->engine->midiMessage(status, data1, data2, timestampNs);
}

JNI_FN(void, nSetMidiConfig)(JNIEnv*, jclass, jlong handle, jint channel, jboolean clockSync,
                             jboolean transportFollow, jfloat offsetMs) {
    MidiConfig c;
    c.channel = channel;
    c.clockSync = clockSync == JNI_TRUE;
    c.transportFollow = transportFollow == JNI_TRUE;
    c.syncOffsetMs = offsetMs;
    H(handle)->engine->setMidiConfig(c);
}

// ---- Export ----------------------------------------------------------------------------

JNI_FN(jint, nRender)(JNIEnv* env, jclass, jlong handle, jstring path, jint sampleRate, jint bitDepth, jint mode,
                      jint loops, jfloat tailSeconds, jboolean includeMetronome, jstring stemsDir) {
    RenderOptions o;
    o.path = toString(env, path);
    o.sampleRate = sampleRate;
    o.bitDepth = bitDepth;
    o.mode = static_cast<PlaybackMode>(mode);
    o.loops = loops;
    o.tailSeconds = tailSeconds;
    o.includeMetronome = includeMetronome == JNI_TRUE;
    o.stemsDir = toString(env, stemsDir);
    return H(handle)->engine->renderToFile(o);
}

JNI_FN(void, nSetInterpolation)(JNIEnv*, jclass, jlong handle, jint mode) {
    H(handle)->engine->setInterpolation(static_cast<Interpolation>(std::min(4, std::max(0, static_cast<int>(mode)))));
}

// ---- Sortie audio : latence, tampon, périphérique ------------------------------------

// out: [sampleRate, framesPerBurst, bufferFrames, capacityFrames, latencyMs]
JNI_FN(void, nAudioInfo)(JNIEnv* env, jclass, jlong handle, jdoubleArray out) {
    Handle* h = H(handle);
    const AudioDeviceInfo i = h->device ? h->device->info() : AudioDeviceInfo{};
    const jdouble values[5] = {static_cast<double>(i.sampleRate), static_cast<double>(i.framesPerBurst),
                               static_cast<double>(i.bufferFrames), static_cast<double>(i.capacityFrames), i.latencyMs};
    env->SetDoubleArrayRegion(out, 0, std::min<jsize>(5, env->GetArrayLength(out)), values);
}

JNI_FN(jboolean, nSetBufferFrames)(JNIEnv*, jclass, jlong handle, jint frames) {
    Handle* h = H(handle);
    h->bufferFrames = std::max(0, static_cast<int>(frames));
    return (!h->device || h->device->setBufferFrames(h->bufferFrames)) ? JNI_TRUE : JNI_FALSE;
}

JNI_FN(jobjectArray, nOutputDevices)(JNIEnv* env, jclass, jlong handle) {
    Handle* h = H(handle);
    const std::vector<std::string> names = h->device ? h->device->outputDevices() : std::vector<std::string>{};
    jclass stringClass = env->FindClass("java/lang/String");
    jobjectArray array = env->NewObjectArray(static_cast<jsize>(names.size()), stringClass, nullptr);
    for (size_t k = 0; k < names.size(); ++k) {
        jstring s = javaString(env, names[k]);
        env->SetObjectArrayElement(array, static_cast<jsize>(k), s);
        env->DeleteLocalRef(s);
    }
    return array;
}

JNI_FN(jboolean, nSetOutputDevice)(JNIEnv* env, jclass, jlong handle, jstring name) {
    Handle* h = H(handle);
    h->outputDevice = toString(env, name);
    return (!h->device || h->device->setOutputDevice(h->outputDevice)) ? JNI_TRUE : JNI_FALSE;
}

// ---- Diagnostics ---------------------------------------------------------------------

// out: [voicesStolen, commandsDropped, midiDropped, notesDropped, xruns (-1 = unknown),
//       peak CPU load (per mille, since the previous call), buffer frames, log messages dropped]
JNI_FN(void, nStats)(JNIEnv* env, jclass, jlong handle, jlongArray out) {
    Handle* h = H(handle);
    const EngineStats st = h->engine->stats();
    const jlong values[8] = {st.voicesStolen, st.commandsDropped, st.midiDropped, st.notesDropped,
                             h->device ? h->device->xrunCount() : -1,
                             static_cast<jlong>(std::lround(st.peakCpuLoad * 1000.0f)),
                             h->device ? h->device->bufferFrames() : 0, droppedLogMessages()};
    env->SetLongArrayRegion(out, 0, std::min<jsize>(8, env->GetArrayLength(out)), values);
}

// Next engine message as "level<TAB>tag<TAB>text" (level 0..3), or null.
JNI_FN(jstring, nPollLog)(JNIEnv* env, jclass) {
    int level = 0;
    std::string tag, message;
    if (!popLogMessage(level, tag, message)) return nullptr;
    return javaString(env, std::to_string(level) + "\t" + tag + "\t" + message);
}

JNI_FN(jfloat, nRenderProgress)(JNIEnv*, jclass, jlong handle) { return H(handle)->engine->renderProgress(); }

JNI_FN(void, nCancelRender)(JNIEnv*, jclass, jlong handle) { H(handle)->engine->cancelRender(); }
