// Hydrogenoid audio engine — stand-alone tests (desktop).
// Usage: h2engine_tests [scratch-dir] [optional flac file]
// Copyright (C) 2026 Hydrogenoid contributors. GPL-2.0-or-later.
#include <chrono>
#include <cmath>
#include <cstdio>
#include <memory>
#include <string>
#include <vector>

#include "engine.h"
#include "log.h"
#include "sample.h"
#include "wav_writer.h"

using namespace h2;

static int g_failures = 0;
static int g_checks = 0;

#define CHECK(cond, ...)                                              \
    do {                                                              \
        ++g_checks;                                                   \
        if (!(cond)) {                                                \
            ++g_failures;                                             \
            std::printf("FAIL %s:%d: %s — ", __FILE__, __LINE__, #cond); \
            std::printf(__VA_ARGS__);                                 \
            std::printf("\n");                                        \
        }                                                             \
    } while (0)

constexpr int kRate = 48000;

static std::shared_ptr<Sample> impulse(float value = 1.0f, int frames = 64) {
    auto s = std::make_shared<Sample>();
    s->left.assign(frames, 0.0f);
    s->left[0] = value;
    s->frames = frames;
    s->sampleRate = kRate;
    return s;
}

static std::shared_ptr<Sample> constant(float value, int frames) {
    auto s = std::make_shared<Sample>();
    s->left.assign(frames, value);
    s->frames = frames;
    s->sampleRate = kRate;
    return s;
}

static KitInstrument instrument(const std::string& name, std::shared_ptr<Sample> sample) {
    KitInstrument ki;
    ki.name = name;
    Component c;
    Layer l;
    l.sample = std::move(sample);
    c.layers.push_back(l);
    ki.components.push_back(c);
    return ki;
}

static SongNote note(int position, int instr, float velocity = 1.0f) {
    SongNote n;
    n.position = position;
    n.instrument = instr;
    n.velocity = velocity;
    return n;
}

// Renders `frames` frames and returns the left channel.
static std::vector<float> render(Engine& e, int frames, std::vector<float>* right = nullptr) {
    std::vector<float> l(frames), r(frames);
    std::vector<float> buf(static_cast<size_t>(frames) * 2);
    e.process(buf.data(), frames);
    for (int i = 0; i < frames; ++i) {
        l[i] = buf[2 * i];
        r[i] = buf[2 * i + 1];
    }
    if (right != nullptr) *right = r;
    return l;
}

static std::vector<int> onsets(const std::vector<float>& x, float threshold = 0.05f) {
    std::vector<int> out;
    for (int i = 0; i < static_cast<int>(x.size()); ++i) {
        if (std::fabs(x[i]) > threshold && (i == 0 || std::fabs(x[i - 1]) <= threshold)) out.push_back(i);
    }
    return out;
}

static void setupPatternMode(Engine& e, std::shared_ptr<Kit> kit, SongPattern pattern, float bpm) {
    e.commitKit(kit);
    auto song = std::make_shared<Song>();
    song->bpm = bpm;
    song->patterns.push_back(std::move(pattern));
    e.commitSong(song);
    e.setMaster(1.0f, false);
    e.setMode(PlaybackMode::Pattern);
    e.setPatternSelection({0}, true);
}

static void testQuarterNotes() {
    Engine e(kRate);
    auto kit = std::make_shared<Kit>();
    kit->instruments.push_back(instrument("kick", impulse()));
    SongPattern p;
    p.length = 192;
    for (int t : {0, 48, 96, 144}) p.notes.push_back(note(t, 0, t == 96 ? 0.5f : 1.0f));
    setupPatternMode(e, kit, p, 120.0f);
    e.play();
    // 120 BPM at 48 kHz: 500 frames per tick, 24000 frames per quarter.
    const auto x = render(e, 96000 + 100);
    const auto o = onsets(x);
    CHECK(o.size() == 5, "expected 5 onsets (4 + loop), got %zu", o.size());
    const int expected[] = {0, 24000, 48000, 72000, 96000};
    for (size_t k = 0; k < o.size() && k < 5; ++k) {
        CHECK(o[k] == expected[k], "onset %zu at %d, expected %d", k, o[k], expected[k]);
    }
    CHECK(std::fabs(x[48000] - 0.5f) < 1e-4f, "velocity 0.5 gives %f", x[48000]);
    CHECK(std::fabs(x[24000] - 1.0f) < 1e-4f, "velocity 1.0 gives %f", x[24000]);
}

static void testSwingAndLeadLag() {
    Engine e(kRate);
    auto kit = std::make_shared<Kit>();
    kit->instruments.push_back(instrument("hat", impulse()));
    SongPattern p;
    p.length = 192;
    p.notes.push_back(note(12, 0));       // off-beat 16th: swung
    SongNote late = note(96, 0);
    late.leadLag = -1.0f;                  // 5 ticks early
    p.notes.push_back(late);
    setupPatternMode(e, kit, p, 120.0f);
    e.setGroove(0.5f, 0.0f, 0.0f);
    e.play();
    const auto o = onsets(render(e, 96000));
    CHECK(o.size() == 2, "expected 2 onsets, got %zu", o.size());
    if (o.size() == 2) {
        CHECK(o[0] == 12 * 500 + 1500, "swing: onset %d, expected %d", o[0], 12 * 500 + 1500);
        CHECK(o[1] == 96 * 500 - 2500, "lead: onset %d, expected %d", o[1], 96 * 500 - 2500);
    }
}

static void testSongModeTimeline() {
    Engine e(kRate);
    auto kit = std::make_shared<Kit>();
    kit->instruments.push_back(instrument("kick", impulse()));
    auto song = std::make_shared<Song>();
    song->bpm = 120.0f;
    song->timelineEnabled = true;
    SongPattern a;
    a.length = 192;
    a.notes.push_back(note(0, 0));
    SongPattern b;
    b.length = 96;                        // half bar
    b.notes.push_back(note(0, 0));
    b.notes.push_back(note(48, 0));
    song->patterns = {a, b};
    SongColumn c0, c1, c2;
    c0.patterns = {0};
    c1.patterns = {1};
    c2.patterns = {0};
    c2.bpm = 60.0f;                       // tempo marker on the third column
    song->columns = {c0, c1, c2};
    e.commitKit(kit);
    e.commitSong(song);
    e.setMaster(1.0f, false);
    e.setMode(PlaybackMode::Song);
    e.play();
    // Column 0: 192 ticks at 500 f/t = 96000; column 1: 96 ticks = 48000 (notes at 96000, 120000);
    // column 2 at 60 BPM starts at 144000.
    const auto x = render(e, 150000 + 100);
    const auto o = onsets(x);
    const int expected[] = {0, 96000, 120000, 144000};
    CHECK(o.size() == 4, "expected 4 onsets, got %zu", o.size());
    for (size_t k = 0; k < o.size() && k < 4; ++k) {
        CHECK(o[k] == expected[k], "song onset %zu at %d, expected %d", k, o[k], expected[k]);
    }
    const TransportInfo t = e.transport();
    CHECK(t.column == 2, "column %d, expected 2", t.column);
    CHECK(std::fabs(t.bpm - 60.0f) < 1e-3f, "bpm %f, expected 60", t.bpm);
}

static void testLayersAndMuteGroup() {
    Engine e(kRate);
    auto kit = std::make_shared<Kit>();
    KitInstrument hat;
    hat.name = "hat";
    Component comp;
    Layer soft, hard;
    soft.sample = constant(0.25f, 20000);
    soft.maxVelocity = 0.5f;
    hard.sample = constant(0.75f, 20000);
    hard.minVelocity = 0.5f;
    comp.layers = {soft, hard};
    hat.components.push_back(comp);
    hat.params.applyVelocity = false;
    hat.params.muteGroup = 1;
    KitInstrument closed = instrument("closed", impulse(0.0f));
    closed.params.muteGroup = 1;
    kit->instruments = {hat, closed};
    SongPattern p;
    p.length = 192;
    p.notes.push_back(note(0, 0, 0.3f));   // soft layer
    p.notes.push_back(note(4, 1, 1.0f));   // closes the hat (mute group) after 2000 frames
    setupPatternMode(e, kit, p, 120.0f);
    e.play();
    const auto x = render(e, 12000);
    CHECK(std::fabs(x[1000] - 0.25f) < 1e-3f, "soft layer level %f", x[1000]);
    // Release of the default ADSR is 1000 frames: silent well before 6000.
    CHECK(std::fabs(x[6000]) < 1e-3f, "muted by group, level %f", x[6000]);
}

static void testCompressor() {
    Compressor c;
    CompressorParams p;
    p.enabled = true;
    p.thresholdDb = -20.0f;
    p.ratio = 4.0f;
    p.kneeDb = 0.0f;
    p.attackMs = 1.0f;
    p.releaseMs = 50.0f;
    c.prepare(kRate);
    c.setParams(p);
    std::vector<float> l(kRate), r(kRate);
    for (int i = 0; i < kRate; ++i) l[i] = r[i] = (i % 2 == 0) ? 1.0f : -1.0f;   // 0 dBFS
    const float gr = c.process(l.data(), r.data(), kRate);
    // 20 dB over the threshold at 4:1 -> 15 dB of reduction.
    CHECK(std::fabs(gr + 15.0f) < 0.2f, "gain reduction %f dB, expected -15", gr);
    CHECK(std::fabs(gainToDb(std::fabs(l[kRate - 1])) + 15.0f) < 0.2f, "output level %f", l[kRate - 1]);
}

static void testReverbTail() {
    Engine e(kRate);
    auto kit = std::make_shared<Kit>();
    KitInstrument ki = instrument("snare", impulse());
    ki.reverb.enabled = true;
    ki.reverb.wet = 0.5f;
    ki.reverb.dry = 1.0f;
    kit->instruments.push_back(ki);
    SongPattern p;
    p.length = 192;
    p.notes.push_back(note(0, 0));
    setupPatternMode(e, kit, p, 120.0f);
    e.play();
    const auto x = render(e, 20000);
    float tail = 0.0f;
    for (int i = 4000; i < 20000; ++i) tail = std::max(tail, std::fabs(x[i]));
    CHECK(tail > 1e-4f && tail < 0.5f, "reverb tail peak %f", tail);
}

static void testWavRoundTripAndRender(const std::string& dir) {
    const std::string path = dir + "/h2test_roundtrip.wav";
    {
        WavWriter w;
        CHECK(w.open(path, kRate, 24), "open wav for writing");
        std::vector<float> l(1000), r(1000);
        for (int i = 0; i < 1000; ++i) {
            l[i] = std::sin(i * 0.05f) * 0.5f;
            r[i] = -l[i];
        }
        CHECK(w.write(l.data(), r.data(), 1000), "write wav");
        CHECK(w.close(), "close wav");
    }
    SampleLoadError err;
    auto s = loadSampleFile(path, &err);
    CHECK(s != nullptr && err == SampleLoadError::None, "reload wav");
    if (s != nullptr) {
        CHECK(s->frames == 1000, "frames %d", s->frames);
        CHECK(s->isStereo(), "stereo");
        CHECK(std::fabs(s->left[100] - std::sin(100 * 0.05f) * 0.5f) < 1e-4f, "sample value %f", s->left[100]);
        CHECK(std::fabs(s->right[100] + s->left[100]) < 1e-4f, "right channel");
    }

    Engine e(kRate);
    auto kit = std::make_shared<Kit>();
    kit->instruments.push_back(instrument("kick", impulse()));
    auto song = std::make_shared<Song>();
    song->bpm = 120.0f;
    SongPattern p;
    p.length = 192;
    p.notes.push_back(note(0, 0));
    p.notes.push_back(note(96, 0));
    song->patterns.push_back(p);
    SongColumn c;
    c.patterns = {0};
    song->columns = {c, c};
    e.commitKit(kit);
    e.commitSong(song);
    RenderOptions o;
    o.path = dir + "/h2test_render.wav";
    o.sampleRate = 44100;
    o.bitDepth = 16;
    o.mode = PlaybackMode::Song;
    o.tailSeconds = 0.0f;
    o.stemsDir = dir;
    const int rc = e.renderToFile(o);
    CHECK(rc == 0, "render returned %d", rc);
    auto rendered = loadSampleFile(o.path, &err);
    CHECK(rendered != nullptr, "rendered file readable");
    if (rendered != nullptr) {
        // Two 4/4 bars at 120 BPM = 4 s = 176400 frames at 44.1 kHz.
        CHECK(rendered->frames == 176400, "rendered frames %d, expected 176400", rendered->frames);
        CHECK(rendered->is16(), "16-bit render reloaded as 16-bit samples");
        const auto o2 = onsets(rendered->channel(0), 0.5f);
        CHECK(o2.size() == 4, "rendered onsets %zu", o2.size());
        if (o2.size() == 4) CHECK(o2[1] == 44100 && o2[2] == 88200, "positions %d %d", o2[1], o2[2]);
    }
    // Noms courts « 8.3 » (import sur TASCAM DP-008EX) et index des pistes.
    auto stem = loadSampleFile(dir + "/01KICK.WAV", &err);
    CHECK(stem != nullptr && stem->frames == 176400, "stem file 01KICK.WAV");
    FILE* index = std::fopen((dir + "/PISTES.TXT").c_str(), "rb");
    CHECK(index != nullptr, "PISTES.TXT written");
    if (index != nullptr) {
        char line[256] = {0};
        const size_t got = std::fread(line, 1, sizeof(line) - 1, index);
        std::fclose(index);
        line[got] = '\0';
        CHECK(std::string(line).find("01KICK.WAV  kick") != std::string::npos, "PISTES.TXT content: %s", line);
    }
}

// Écrit un WAV PCM 16 bits exact (sans tramage), pour vérifier le stockage 16 bits.
static void writePcm16(const std::string& path, const std::vector<int16_t>& interleaved, int channels, int rate) {
    FILE* f = std::fopen(path.c_str(), "wb");
    if (f == nullptr) return;
    const uint32_t dataBytes = static_cast<uint32_t>(interleaved.size() * 2);
    auto u32 = [&](uint32_t v) { unsigned char b[4] = {static_cast<unsigned char>(v), static_cast<unsigned char>(v >> 8), static_cast<unsigned char>(v >> 16), static_cast<unsigned char>(v >> 24)}; std::fwrite(b, 1, 4, f); };
    auto u16 = [&](uint16_t v) { unsigned char b[2] = {static_cast<unsigned char>(v), static_cast<unsigned char>(v >> 8)}; std::fwrite(b, 1, 2, f); };
    std::fwrite("RIFF", 1, 4, f); u32(36 + dataBytes); std::fwrite("WAVEfmt ", 1, 8, f); u32(16);
    u16(1); u16(static_cast<uint16_t>(channels)); u32(static_cast<uint32_t>(rate));
    u32(static_cast<uint32_t>(rate * channels * 2)); u16(static_cast<uint16_t>(channels * 2)); u16(16);
    std::fwrite("data", 1, 4, f); u32(dataBytes);
    for (int16_t v : interleaved) u16(static_cast<uint16_t>(v));
    std::fclose(f);
}

// Échantillons 16 bits : stockés en 16 bits (moitié moins de mémoire) et joués
// exactement comme leur conversion en flottants.
static void testInt16Samples(const std::string& dir) {
    std::vector<int16_t> stereo, dual;
    for (int i = 0; i < 2000; ++i) {
        const int16_t l = static_cast<int16_t>(std::lround(std::sin(i * 0.031) * 20000.0));
        const int16_t r = static_cast<int16_t>(-l / 2);
        stereo.push_back(l); stereo.push_back(r);
        dual.push_back(l); dual.push_back(l);
    }
    writePcm16(dir + "/h2test_s16.wav", stereo, 2, kRate);
    writePcm16(dir + "/h2test_s16_dual.wav", dual, 2, kRate);
    SampleLoadError err;
    auto s = loadSampleFile(dir + "/h2test_s16.wav", &err);
    CHECK(s != nullptr && s->is16() && s->isStereo() && s->frames == 2000, "16-bit stereo WAV kept as int16");
    if (s == nullptr) return;
    CHECK(s->bytes() == 2000u * 2u * sizeof(int16_t), "memory %zu bytes (half of floats)", s->bytes());
    CHECK(s->left16[123] == stereo[246] && s->right16[123] == stereo[247], "int16 values kept exactly");
    const auto asFloat = s->channel(1);
    CHECK(asFloat[123] == stereo[247] * (1.0f / 32768.0f), "conversion = dr_wav (x / 32768)");
    auto d = loadSampleFile(dir + "/h2test_s16_dual.wav", &err);
    CHECK(d != nullptr && d->is16() && !d->isStereo(), "identical channels stored once");

    // Même son, stocké en 16 bits ou en flottants : rendu identique bit à bit,
    // à hauteur normale (lecture exacte) et transposé (interpolation d'Hermite).
    auto asFloats = std::make_shared<Sample>();
    asFloats->left = s->channel(0);
    asFloats->right = s->channel(1);
    asFloats->frames = s->frames;
    asFloats->sampleRate = s->sampleRate;
    for (float pitch : {0.0f, 3.5f}) {
        std::vector<float> outs[2];
        for (int k = 0; k < 2; ++k) {
            Engine e(kRate);
            auto kit = std::make_shared<Kit>();
            KitInstrument ki = instrument("s", k == 0 ? s : asFloats);
            ki.params.pitchOffset = pitch;
            ki.params.applyVelocity = false;
            kit->instruments.push_back(ki);
            e.commitKit(kit);
            e.setMaster(1.0f, false);
            render(e, 64);
            e.trigger(0, 1.0f);
            outs[k] = render(e, 2048);
        }
        bool same = outs[0] == outs[1];
        float peak = 0.0f;
        for (float v : outs[0]) peak = std::max(peak, std::fabs(v));
        CHECK(same && peak > 0.1f, "int16 and float storage play identically (pitch %.1f, peak %f)", pitch, peak);
    }
}

// Décompte d'une mesure à 120 BPM : quatre clics (un par noire, 24 000 trames),
// puis la première note du pattern pile 2 s après le départ ; un arrêt annule le décompte.
static void testCountIn() {
    Engine e(kRate);
    auto kit = std::make_shared<Kit>();
    kit->instruments.push_back(instrument("kick", impulse()));
    SongPattern p;
    p.length = 192;
    p.notes.push_back(note(0, 0));
    setupPatternMode(e, kit, p, 120.0f);
    e.setMetronome(false, 1.0f);   // les clics du décompte sonnent même sans métronome
    render(e, 64);
    e.play(1);
    const auto x = render(e, 98000);
    for (int k = 0; k < 4; ++k) {
        float peak = 0.0f;
        for (int i = k * 24000; i < k * 24000 + 600; ++i) peak = std::max(peak, std::fabs(x[i]));
        CHECK(peak > 0.05f, "count-in click %d (peak %f)", k, peak);
    }
    CHECK(std::fabs(x[96000] - 1.0f) < 1e-4f, "first note exactly at the end of the count-in: %f", x[96000]);
    CHECK(std::fabs(x[95999]) < 1e-6f && std::fabs(x[90000]) < 1e-6f, "silence just before the downbeat");
    const TransportInfo t = e.transport();
    CHECK(t.playing && t.countInBeats == 0, "transport running after the count-in");

    e.stop(true);
    render(e, 64);
    e.play(2);
    render(e, 30000);
    const TransportInfo during = e.transport();
    CHECK(!during.playing && during.countInBeats == 7, "during a 2-bar count-in: %d beats left", during.countInBeats);
    e.stop(true);
    const auto y = render(e, 200000);
    float rest = 0.0f;
    for (float v : y) rest = std::max(rest, std::fabs(v));
    CHECK(rest < 1e-6f && !e.transport().playing, "stop cancels the count-in (peak %f)", rest);
}

// Automation de vélocité du mode chanson : mêmes cas que AutomationPathTest d'Hydrogen,
// puis rendu (note au début de la colonne 0 et au milieu de la colonne 1).
static void testVelocityAutomation() {
    Song s;
    CHECK(s.velocityFactorAt(0.0f) == 1.0f && s.velocityFactorAt(7.0f) == 1.0f, "no point: default 1");
    s.setVelocityAutomation({{1.0f, 0.5f}});
    CHECK(std::fabs(s.velocityFactorAt(1.0f) - 0.5f) < 1e-6f, "value of an anchor point");
    s.setVelocityAutomation({{1.0f, 0.5f}, {2.0f, 0.7f}});
    CHECK(std::fabs(s.velocityFactorAt(0.0f) - 0.5f) < 1e-6f, "before the first point: first value");
    s.setVelocityAutomation({{1.0f, 0.4f}, {2.0f, 0.6f}});
    CHECK(std::fabs(s.velocityFactorAt(3.0f) - 0.6f) < 1e-6f, "after the last point: last value");
    s.setVelocityAutomation({{2.0f, 0.4f}, {1.0f, 0.9f}, {1.0f, 0.2f}});   // désordre, x répété : le dernier gagne
    CHECK(s.velocityAutomation.size() == 2, "one point per x (%zu)", s.velocityAutomation.size());
    CHECK(std::fabs(s.velocityFactorAt(1.5f) - 0.3f) < 1e-6f, "midpoint value %f", s.velocityFactorAt(1.5f));

    Engine e(kRate);
    auto kit = std::make_shared<Kit>();
    kit->instruments.push_back(instrument("kick", impulse()));
    auto song = std::make_shared<Song>();
    song->bpm = 120.0f;
    SongPattern a;
    a.length = 192;
    a.notes.push_back(note(0, 0, 0.8f));
    a.notes.push_back(note(96, 0, 0.8f));
    song->patterns = {a};
    SongColumn c0, c1;
    c0.patterns = {0};
    c1.patterns = {0};
    song->columns = {c0, c1};
    // De 0,25 (x = 0) à 1,5 (x = 1,5) : facteurs 0,25 ; 0,667 ; 1,083 ; 1,5 pour les notes à x = 0 ; 0,5 ; 1 ; 1,5.
    song->setVelocityAutomation({{0.0f, 0.25f}, {1.5f, 1.5f}});
    e.commitKit(kit);
    e.commitSong(song);
    e.setMaster(1.0f, false);
    e.setMode(PlaybackMode::Song);
    e.play();
    const auto x = render(e, 192000 + 100);
    // 120 BPM : 500 trames par tick ; notes à 0, 48000, 96000, 144000. La dernière (0,8 × 1,5) est plafonnée à 1.
    const float factors[] = {0.25f, 0.25f + 1.25f / 3.0f, 0.25f + 2.5f / 3.0f, 1.5f};
    for (int k = 0; k < 4; ++k) {
        const float expected = std::min(1.0f, 0.8f * factors[k]);
        const float got = std::fabs(x[k * 48000]);
        const float base = std::fabs(x[0]) / std::min(1.0f, 0.8f * factors[0]);   // gain de la vélocité 1
        CHECK(std::fabs(got - base * expected) < 1e-3f * base, "note %d: %f, expected %f", k, got / base, expected);
    }
    // Mode pattern : pas d'automation (comme Hydrogen).
    Engine p(kRate);
    setupPatternMode(p, kit, a, 120.0f);
    p.play();
    const auto y = render(p, 100);
    CHECK(std::fabs(std::fabs(y[0]) - std::fabs(x[0]) / 0.25f) < 1e-3f, "pattern mode ignores the automation");
}

// Interpolations d'Hydrogen (Interpolation.h) : une sinusoïde transposée d'un demi-ton,
// comparée aux formules d'Hydrogen recalculées ici, pour chacun des cinq modes.
static void testInterpolationModes() {
    const int frames = 2000;
    auto s = std::make_shared<Sample>();
    s->left.resize(frames);
    s->right.resize(frames);
    for (int i = 0; i < frames; ++i) s->left[i] = s->right[i] = static_cast<float>(0.5 * std::sin(i * 0.3));
    s->frames = frames;
    s->sampleRate = kRate;
    const char* names[] = {"linear", "cosine", "third", "cubic", "hermite"};
    for (int mode = 0; mode < 5; ++mode) {
        Engine e(kRate);
        auto kit = std::make_shared<Kit>();
        KitInstrument ki = instrument("tone", s);
        ki.params.attack = 0.0f;
        kit->instruments.push_back(ki);
        e.commitKit(kit);
        e.setMaster(1.0f, false);
        e.setInterpolation(static_cast<Interpolation>(mode));
        render(e, 16);
        SongPattern p;
        p.length = 192;
        SongNote n = note(0, 0, 1.0f);
        n.pitch = 1.0f;   // un demi-ton plus haut
        p.notes.push_back(n);
        setupPatternMode(e, kit, p, 120.0f);
        e.setInterpolation(static_cast<Interpolation>(mode));
        e.play();
        const auto x = render(e, 600);
        // Référence : formules d'Hydrogen (pas en float, position accumulée en double).
        const float step = static_cast<float>(std::pow(1.0594630943593, 1.0));
        double pos = 0.0;
        double worst = 0.0;
        std::vector<float> expect(600);
        for (int i = 0; i < 600; ++i) {
            const int k = static_cast<int>(pos);
            const double mu = pos - k;
            auto at = [&](int j) { return (j >= 0 && j < frames) ? s->left[j] : 0.0f; };
            const float y0 = at(k - 1), y1 = at(k), y2 = at(k + 1), y3 = at(k + 2);
            double v;
            switch (mode) {
            case 1: { const double mu2 = (1 - std::cos(mu * 3.14159)) / 2; v = y1 * (1 - mu2) + y2 * mu2; break; }
            case 2: { const float c0 = y1, c1 = 0.5f * (y2 - y0), c3 = 1.5f * (y1 - y2) + 0.5f * (y3 - y0), c2 = y0 - y1 + c1 - c3;
                      v = ((c3 * mu + c2) * mu + c1) * mu + c0; break; }
            case 3: { const double mu2 = mu * mu, a0 = y3 - y2 - y0 + y1, a1 = y0 - y1 - a0, a2 = y2 - y0;
                      v = a0 * mu * mu2 + a1 * mu2 + a2 * mu + y1; break; }
            case 4: { const double mu2 = mu * mu, a0 = -0.5 * y0 + 1.5 * y1 - 1.5 * y2 + 0.5 * y3,
                      a1 = y0 - 2.5 * y1 + 2 * y2 - 0.5 * y3, a2 = -0.5 * y0 + 0.5 * y2;
                      v = a0 * mu * mu2 + a1 * mu2 + a2 * mu + y1; break; }
            default: v = y1 * (1 - mu) + y2 * mu; break;
            }
            expect[i] = static_cast<float>(v);
            pos += step;
        }
        // Le rendu applique un gain constant (vélocité, panoramique) : on le mesure puis on compare.
        double num = 0.0, den = 0.0;
        for (int i = 0; i < 600; ++i) { num += x[i] * expect[i]; den += expect[i] * expect[i]; }
        const double g = den > 0 ? num / den : 0.0;
        for (int i = 0; i < 600; ++i) worst = std::max(worst, std::fabs(x[i] - g * expect[i]));
        CHECK(worst < 1e-5 && g > 0.1, "interpolation %s matches Hydrogen (max error %g, gain %f)", names[mode], worst, g);
    }
}

// Éditeur d'échantillons d'Hydrogen (Sample::apply_loops/velocity/pan) : rampe dont chaque
// trame vaut son numéro, pour vérifier chaque recopie.
static void testSampleEdits() {
    Sample ramp;
    ramp.frames = 100;
    ramp.sampleRate = kRate;
    for (int i = 0; i < 100; ++i) {
        ramp.left.push_back(static_cast<float>(i));
        ramp.right.push_back(static_cast<float>(i));
    }
    auto values = [](const std::shared_ptr<Sample>& s) {
        std::vector<int> v;
        for (int i = 0; i < s->frames; ++i) v.push_back(static_cast<int>(s->left[i]));
        return v;
    };
    std::string warning;
    SampleEdits none;
    CHECK(applySampleEdits(ramp, none, &warning) == nullptr, "no edit: sample unchanged");

    SampleEdits fwd;
    fwd.startFrame = 10; fwd.loopFrame = 20; fwd.endFrame = 30; fwd.loops = 2;
    auto a = applySampleEdits(ramp, fwd, &warning);
    std::vector<int> expectA;
    for (int i = 10; i < 30; ++i) expectA.push_back(i);
    for (int k = 0; k < 2; ++k) for (int i = 20; i < 30; ++i) expectA.push_back(i);
    CHECK(a != nullptr && values(a) == expectA, "forward loops: start..end then loop..end twice");

    SampleEdits rev;
    rev.mode = 1; rev.startFrame = 10; rev.loopFrame = 20; rev.endFrame = 30;
    auto b = applySampleEdits(ramp, rev, &warning);
    std::vector<int> expectB;
    for (int i = 10; i < 20; ++i) expectB.push_back(i);
    for (int j = 30; j > 20; --j) expectB.push_back(j);   // Hydrogen lit la trame « fin » incluse
    CHECK(b != nullptr && values(b) == expectB, "reverse without loops: start..loop, then end..loop backwards");

    SampleEdits pp;
    pp.mode = 2; pp.startFrame = 0; pp.loopFrame = 90; pp.endFrame = 95; pp.loops = 2;
    auto c = applySampleEdits(ramp, pp, &warning);
    std::vector<int> expectC;
    for (int i = 0; i < 95; ++i) expectC.push_back(i);
    for (int i = 95; i > 90; --i) expectC.push_back(i);   // Hydrogen commence l'aller-retour par le retour
    for (int i = 90; i < 95; ++i) expectC.push_back(i);   // puis l'aller
    CHECK(c != nullptr && values(c) == expectC, "ping-pong loops alternate");

    SampleEdits bad;
    bad.startFrame = 50; bad.loopFrame = 40; bad.endFrame = 60;
    warning.clear();
    CHECK(applySampleEdits(ramp, bad, &warning) != nullptr || !warning.empty(), "invalid loops reported");
    CHECK(!warning.empty(), "invalid loops ignored with a warning");

    // Volume : de 1 (valeur 0) à 0 (valeur 91), linéaire sur toute la longueur.
    Sample ones = ramp;
    std::fill(ones.left.begin(), ones.left.end(), 1.0f);
    std::fill(ones.right.begin(), ones.right.end(), 1.0f);
    SampleEdits vol;
    vol.volume = {{0, 0}, {841, 91}};
    auto d = applySampleEdits(ones, vol, &warning);
    CHECK(d != nullptr && std::fabs(d->left[0] - 1.0f) < 1e-6f && std::fabs(d->left[50] - 0.5f) < 1e-3f && d->left[99] < 0.02f,
          "volume envelope ramps down (%f %f %f)", d ? d->left[0] : -1.0f, d ? d->left[50] : -1.0f, d ? d->left[99] : -1.0f);
    // Panoramique tout à gauche (valeur 0) : la droite est coupée, la gauche intacte.
    SampleEdits pan;
    pan.pan = {{0, 0}, {841, 0}};
    auto p2 = applySampleEdits(ones, pan, &warning);
    CHECK(p2 != nullptr && p2->left[40] == 1.0f && std::fabs(p2->right[40]) < 1e-6f, "pan envelope hard left");
}

// Les nombres dénormaux sont remis à zéro pendant le rendu, puis le mode est rétabli.
static void testNoDenormals() {
    volatile float tiny = 1.0e-39f;   // dénormal
    float inside = 1.0f;
    {
        ScopedNoDenormals guard;
        inside = tiny * 0.5f;
    }
    const float outside = tiny * 0.5f;
    CHECK(inside == 0.0f, "denormal flushed inside the guard (%g)", static_cast<double>(inside));
    CHECK(outside != 0.0f, "denormals restored after the guard (%g)", static_cast<double>(outside));
}

// Journal natif et compteurs remontés à l'application.
static void testDiagnostics() {
    int level = 0;
    std::string tag, message;
    bool renderStarted = false, renderDone = false;
    while (popLogMessage(level, tag, message)) {
        if (tag == "export" && message.find("Rendu de h2test_render.wav") == 0) renderStarted = true;
        if (tag == "export" && message.find("Rendu terminé : 176400 trames") == 0) renderDone = true;
    }
    CHECK(renderStarted && renderDone, "render messages in the engine log");

    Engine e(kRate);
    auto kit = std::make_shared<Kit>();
    kit->instruments.push_back(instrument("long", constant(0.001f, kRate)));
    e.commitKit(kit);
    e.setMaster(1.0f, false);
    render(e, 64);
    for (int i = 0; i < kMaxVoices + 10; ++i) e.trigger(0, 1.0f);
    render(e, 64);
    const EngineStats st = e.stats();
    CHECK(st.voicesStolen == 10, "voices stolen %d, expected 10", st.voicesStolen);
    CHECK(st.commandsDropped == 0 && st.midiDropped == 0 && st.notesDropped == 0, "nothing dropped");
    e.setCpuLoad(0.42f);
    e.setCpuLoad(0.10f);
    CHECK(std::fabs(e.stats().peakCpuLoad - 0.42f) < 1e-6f, "peak CPU load kept until read");
    CHECK(e.stats().peakCpuLoad == 0.0f, "peak CPU load reset after read");
}

static long long nowNs() {
    return std::chrono::duration_cast<std::chrono::nanoseconds>(std::chrono::steady_clock::now().time_since_epoch()).count();
}

// Horloge MIDI à 120 BPM : 24 impulsions par noire, soit 1000 trames à 48 kHz.
static void testMidiClockSync() {
    Engine e(kRate);
    auto kit = std::make_shared<Kit>();
    kit->instruments.push_back(instrument("kick", impulse()));
    SongPattern p;
    p.length = 192;
    p.notes.push_back(note(0, 0));
    setupPatternMode(e, kit, p, 90.0f);   // tempo de départ différent
    MidiConfig cfg;
    cfg.clockSync = true;
    cfg.transportFollow = true;
    e.setMidiConfig(cfg);
    render(e, 64);
    const long long t0 = nowNs() + 50'000'000LL;   // dans le futur : latence nulle
    const double interval = 60.0e9 / (120.0 * 24.0);
    e.midiMessage(0xFA, 0, 0, t0 - 1000);
    std::vector<float> all;
    for (int k = 0; k < 24 * 8; ++k) {
        e.midiMessage(0xF8, 0, 0, t0 + static_cast<long long>(k * interval));
        const auto block = render(e, 1000);
        all.insert(all.end(), block.begin(), block.end());
    }
    const TransportInfo t = e.transport();
    CHECK(t.playing, "transport started by MIDI Start + clock");
    CHECK(std::fabs(t.bpm - 120.0f) < 0.5f, "bpm %f, expected 120", t.bpm);
    CHECK(t.clockLocked, "clock locked");
    // 8 noires écoulées = 2 mesures : le kick a sonné au début de chaque mesure.
    const auto o = onsets(all);
    CHECK(o.size() >= 2, "onsets %zu", o.size());
    if (o.size() >= 2) {
        // Une mesure à 120 BPM = 96 000 trames (tolérance : correction de phase).
        CHECK(std::abs((o[1] - o[0]) - 96000) < 1500, "bar length %d", o[1] - o[0]);
    }
    e.midiMessage(0xFC, 0, 0, 0);
    render(e, 64);
    CHECK(!e.transport().playing, "MIDI Stop stops the transport");
}

static void testMidiNoteTriggers() {
    Engine e(kRate);
    auto kit = std::make_shared<Kit>();
    KitInstrument a = instrument("kick", impulse(1.0f));
    a.params.midiNote = 36;
    KitInstrument b = instrument("snare", impulse(0.5f));
    b.params.midiNote = 38;
    b.params.applyVelocity = false;
    kit->instruments = {a, b};
    e.commitKit(kit);
    e.setMaster(1.0f, false);
    render(e, 64);
    e.midiMessage(0x99, 38, 100, 0);   // canal 10, note 38 -> snare
    const auto x = render(e, 256);
    CHECK(std::fabs(x[0] - 0.5f) < 1e-3f, "note 38 played the snare: %f", x[0]);
    MidiConfig cfg;
    cfg.channel = 0;                    // canal 1 seulement
    e.setMidiConfig(cfg);
    render(e, 64);
    e.midiMessage(0x99, 36, 127, 0);
    const auto y = render(e, 256);
    CHECK(std::fabs(y[0]) < 1e-6f, "channel filter ignores channel 10");
}

static void testFlac(const std::string& path) {
    SampleLoadError err;
    auto s = loadSampleFile(path, &err);
    CHECK(s != nullptr && s->frames > 0 && s->sampleRate == 44100, "flac decode %s", path.c_str());
}

int main(int argc, char** argv) {
    const std::string dir = argc > 1 ? argv[1] : "/tmp";
    testQuarterNotes();
    testSwingAndLeadLag();
    testSongModeTimeline();
    testLayersAndMuteGroup();
    testInterpolationModes();
    testSampleEdits();
    testCompressor();
    testReverbTail();
    testWavRoundTripAndRender(dir);
    testDiagnostics();
    testInt16Samples(dir);
    testNoDenormals();
    testCountIn();
    testVelocityAutomation();
    testMidiClockSync();
    testMidiNoteTriggers();
    if (argc > 2) testFlac(argv[2]);
    std::printf("%d checks, %d failures\n", g_checks, g_failures);
    return g_failures == 0 ? 0 : 1;
}
