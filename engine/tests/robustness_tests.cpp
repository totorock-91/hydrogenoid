// Hydrogenoid audio engine — robustness tests, meant to run under sanitizers
// (CMake option H2_SANITIZE=address|thread):
//   1. fuzzing of the sample decoders (WAV 16/24 bits, FLAC, Ogg) with corrupted bytes;
//   2. stress: a "UI" thread hammers the engine with commands while the audio
//      thread renders, plus a log poller — the threads of the real application.
// Copyright (C) 2026 Hydrogenoid contributors. GPL-2.0-or-later.
//
// Usage: h2engine_robustness <sample.flac> [fuzz iterations per input] [stress seconds]

#include <atomic>
#include <chrono>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <fstream>
#include <iterator>
#include <memory>
#include <string>
#include <thread>
#include <vector>

#include "engine.h"
#include "log.h"
#include "sample.h"

using namespace h2;

static int g_failures = 0;
static int g_checks = 0;

#define CHECK(cond, ...)                                                       \
    do {                                                                       \
        ++g_checks;                                                            \
        if (!(cond)) {                                                         \
            ++g_failures;                                                      \
            std::fprintf(stderr, "FAIL %s:%d: %s — ", __FILE__, __LINE__, #cond); \
            std::fprintf(stderr, __VA_ARGS__);                                 \
            std::fprintf(stderr, "\n");                                        \
        }                                                                      \
    } while (0)

// Deterministic generator (xorshift64*): reproducible failures.
struct Rng {
    uint64_t s;
    explicit Rng(uint64_t seed) : s(seed ? seed : 1) {}
    uint64_t next() {
        s ^= s >> 12;
        s ^= s << 25;
        s ^= s >> 27;
        return s * 2685821657736338717ull;
    }
    int below(int n) { return n <= 0 ? 0 : static_cast<int>(next() % static_cast<uint64_t>(n)); }
};

// ---------------------------------------------------------------------------
// Inputs
// ---------------------------------------------------------------------------

static void put16(std::vector<unsigned char>& b, uint32_t v) {
    b.push_back(v & 0xFF);
    b.push_back((v >> 8) & 0xFF);
}
static void put32(std::vector<unsigned char>& b, uint32_t v) {
    put16(b, v & 0xFFFF);
    put16(b, v >> 16);
}

// PCM WAV in memory (16 or 24 bits, stereo), a short decaying tone.
static std::vector<unsigned char> makeWav(int bits, int frames) {
    const int channels = 2;
    const int bytesPerSample = bits / 8;
    std::vector<unsigned char> b;
    const uint32_t dataBytes = static_cast<uint32_t>(frames * channels * bytesPerSample);
    b.insert(b.end(), {'R', 'I', 'F', 'F'});
    put32(b, 36 + dataBytes);
    b.insert(b.end(), {'W', 'A', 'V', 'E', 'f', 'm', 't', ' '});
    put32(b, 16);
    put16(b, 1);
    put16(b, channels);
    put32(b, 44100);
    put32(b, 44100 * channels * bytesPerSample);
    put16(b, channels * bytesPerSample);
    put16(b, bits);
    b.insert(b.end(), {'d', 'a', 't', 'a'});
    put32(b, dataBytes);
    for (int i = 0; i < frames; ++i) {
        const double v = std::sin(i * 0.07) * std::exp(-i / 800.0);
        for (int c = 0; c < channels; ++c) {
            const int32_t q = static_cast<int32_t>(v * (bits == 16 ? 32000.0 : 8000000.0));
            for (int k = 0; k < bytesPerSample; ++k) b.push_back(static_cast<unsigned char>((q >> (8 * k)) & 0xFF));
        }
    }
    return b;
}

static std::vector<unsigned char> readFile(const std::string& path) {
    std::ifstream f(path, std::ios::binary);
    return std::vector<unsigned char>(std::istreambuf_iterator<char>(f), std::istreambuf_iterator<char>());
}

// One random corruption: flipped bits, overwritten bytes (more often in the header),
// truncation, inserted or removed bytes, huge chunk sizes.
static std::vector<unsigned char> mutate(const std::vector<unsigned char>& in, Rng& r) {
    std::vector<unsigned char> b = in;
    const int kind = r.below(6);
    const int header = std::min<int>(static_cast<int>(b.size()), 128);
    switch (kind) {
    case 0: {   // bit flips
        const int n = 1 + r.below(8);
        for (int k = 0; k < n && !b.empty(); ++k) b[r.below(static_cast<int>(b.size()))] ^= static_cast<unsigned char>(1u << r.below(8));
        break;
    }
    case 1: {   // header bytes overwritten
        const int n = 1 + r.below(6);
        for (int k = 0; k < n && header > 0; ++k) b[r.below(header)] = static_cast<unsigned char>(r.next());
        break;
    }
    case 2:     // truncation
        b.resize(static_cast<size_t>(r.below(static_cast<int>(b.size()) + 1)));
        break;
    case 3: {   // inserted garbage
        const int at = r.below(static_cast<int>(b.size()) + 1);
        const int n = 1 + r.below(64);
        std::vector<unsigned char> junk(static_cast<size_t>(n));
        for (auto& c : junk) c = static_cast<unsigned char>(r.next());
        b.insert(b.begin() + at, junk.begin(), junk.end());
        break;
    }
    case 4: {   // removed bytes
        if (b.size() > 2) {
            const int at = r.below(static_cast<int>(b.size()) - 1);
            const int n = 1 + r.below(std::min<int>(64, static_cast<int>(b.size()) - at - 1));
            b.erase(b.begin() + at, b.begin() + at + n);
        }
        break;
    }
    default: {  // a 32-bit field of the header set to an extreme value
        if (header >= 8) {
            const int at = r.below(header - 4);
            const uint32_t values[] = {0u, 1u, 0x7FFFFFFFu, 0x80000000u, 0xFFFFFFFFu, 0xFFFFFFF0u};
            const uint32_t v = values[r.below(6)];
            for (int k = 0; k < 4; ++k) b[static_cast<size_t>(at + k)] = static_cast<unsigned char>((v >> (8 * k)) & 0xFF);
        }
        break;
    }
    }
    return b;
}

// ---------------------------------------------------------------------------
// 1. Decoder fuzzing
// ---------------------------------------------------------------------------

static void fuzzDecoders(const std::string& flacPath, int iterations) {
    struct Input {
        const char* name;
        std::vector<unsigned char> bytes;
    };
    std::vector<Input> inputs;
    inputs.push_back({"wav16", makeWav(16, 3000)});
    inputs.push_back({"wav24", makeWav(24, 3000)});
    auto flac = readFile(flacPath);
    if (!flac.empty()) inputs.push_back({"flac", flac});
    // A minimal Ogg page header: the Vorbis decoder must reject the rest cleanly.
    std::vector<unsigned char> ogg = {'O', 'g', 'g', 'S', 0, 2, 0, 0, 0, 0, 0, 0, 0, 0, 1, 0, 0, 0,
                                      0, 0, 0, 0, 0, 0, 0, 0, 1, 30, 1, 'v', 'o', 'r', 'b', 'i', 's'};
    ogg.resize(ogg.size() + 24, 0);
    inputs.push_back({"ogg", ogg});

    for (const auto& in : inputs) {
        SampleLoadError err = SampleLoadError::None;
        auto clean = loadSampleFromMemory(in.bytes, in.name, &err);
        if (std::strcmp(in.name, "ogg") != 0) {
            CHECK(clean != nullptr && clean->frames > 0, "%s decodes before fuzzing", in.name);
        }
        Rng r(0x5EED0000u + static_cast<uint64_t>(in.bytes.size()));
        int decoded = 0;
        for (int it = 0; it < iterations; ++it) {
            const auto bytes = mutate(in.bytes, r);
            auto s = loadSampleFromMemory(bytes, in.name, &err);
            if (s != nullptr) {
                ++decoded;
                // Whatever was decoded must be coherent and readable to the end.
                const bool coherent = s->frames >= 0 && s->sampleRate > 0 &&
                                      (s->is16() ? static_cast<int>(s->left16.size()) >= s->frames
                                                 : static_cast<int>(s->left.size()) >= s->frames);
                CHECK(coherent, "%s iteration %d: incoherent sample (%d frames)", in.name, it, s->frames);
                if (coherent && s->frames > 0) {
                    const auto ch = s->channel(1);
                    volatile float sink = ch.empty() ? 0.0f : ch.back();
                    (void)sink;
                }
            }
        }
        std::printf("fuzz %-5s : %d entrées corrompues, %d encore décodables, aucun plantage\n", in.name, iterations, decoded);
    }
}

// ---------------------------------------------------------------------------
// 1b. Sample editor settings from files: any values, never outside the sample
// ---------------------------------------------------------------------------

static void fuzzSampleEdits(int iterations) {
    Sample base;
    base.frames = 3000;
    base.sampleRate = 44100;
    for (int i = 0; i < base.frames; ++i) {
        base.left.push_back(static_cast<float>(std::sin(i * 0.05)));
        base.right.push_back(static_cast<float>(std::cos(i * 0.05)));
    }
    Rng r(0xED17);
    auto value = [&](int scale) {
        const int pick = r.below(8);
        if (pick == 0) return -r.below(5000);
        if (pick == 1) return 2147483647;
        if (pick == 2) return -2147483647 - 1;
        return r.below(scale);
    };
    int applied = 0;
    for (int it = 0; it < iterations; ++it) {
        SampleEdits e;
        e.mode = value(4);
        e.startFrame = value(3200);
        e.loopFrame = value(3200);
        e.endFrame = value(3200);
        e.loops = value(12);
        const int nv = r.below(6), np = r.below(6);
        for (int k = 0; k < nv; ++k) e.volume.emplace_back(value(1000), value(120));
        for (int k = 0; k < np; ++k) e.pan.emplace_back(value(1000), value(120));
        std::string warning;
        auto s = applySampleEdits(base, e, &warning);
        if (s != nullptr) {
            ++applied;
            CHECK(s->frames >= 0 && static_cast<int>(s->left.size()) == s->frames && static_cast<int>(s->right.size()) == s->frames,
                  "edit %d: incoherent sample (%d frames)", it, s->frames);
        }
    }
    std::printf("réglages d'échantillon : %d jeux aberrants, %d appliqués, aucun plantage\n", iterations, applied);
}

// ---------------------------------------------------------------------------
// 2. Threads: UI commands + audio rendering + log polling
// ---------------------------------------------------------------------------

static std::shared_ptr<Sample> tone(int frames, float freq) {
    auto s = std::make_shared<Sample>();
    s->left.resize(static_cast<size_t>(frames));
    s->right.resize(static_cast<size_t>(frames));
    for (int i = 0; i < frames; ++i) {
        s->left[i] = s->right[i] = static_cast<float>(std::sin(i * freq) * std::exp(-i / 2000.0));
    }
    s->frames = frames;
    s->sampleRate = 48000;
    return s;
}

static std::shared_ptr<Kit> makeKit(int variant) {
    auto kit = std::make_shared<Kit>();
    for (int i = 0; i < 4 + variant % 3; ++i) {
        KitInstrument ki;
        ki.name = "inst" + std::to_string(i);
        Component c;
        Layer l;
        l.sample = tone(4000 + 500 * i, 0.02f + 0.01f * i);
        l.minVelocity = 0.0f;
        l.maxVelocity = 1.0f;
        c.layers.push_back(l);
        ki.components.push_back(c);
        ki.params.midiNote = 36 + i;
        ki.params.muteGroup = (i == 2 || i == 3) ? 1 : -1;
        ki.reverb.enabled = (variant % 4 == 0 && i == 1);
        ki.compressor.enabled = (variant % 3 == 0 && i == 0);
        kit->instruments.push_back(ki);
    }
    return kit;
}

static std::shared_ptr<Song> makeSong(int variant) {
    auto song = std::make_shared<Song>();
    song->bpm = 90.0f + static_cast<float>(variant % 80);
    song->swing = (variant % 5) * 0.1f;
    for (int p = 0; p < 3; ++p) {
        SongPattern pat;
        pat.length = (p == 1) ? 96 : 192;
        for (int t = 0; t < pat.length; t += 12) {
            SongNote n;
            n.position = t;
            n.instrument = (t / 12 + p) % 4;
            n.velocity = 0.5f + 0.05f * static_cast<float>((t / 12) % 10);
            n.leadLag = ((t / 12) % 3 - 1) * 0.3f;
            n.length = (t % 24 == 0) ? 6 : -1;
            pat.notes.push_back(n);
        }
        song->patterns.push_back(std::move(pat));
    }
    for (int c = 0; c < 6; ++c) {
        SongColumn col;
        col.patterns = {c % 3, (c + 1) % 3};
        col.bpm = (c == 3) ? 140.0f : 0.0f;
        song->columns.push_back(col);
    }
    song->timelineEnabled = variant % 2 == 0;
    if (variant % 3 == 0) song->setVelocityAutomation({{0.0f, 0.3f}, {3.0f, 1.4f}, {6.0f, 0.5f}});
    song->finalize();
    return song;
}

static void stressThreads(double seconds) {
    Engine e(48000);
    e.commitKit(makeKit(0));
    e.commitSong(makeSong(0));
    e.setMaster(0.8f, true);
    e.setMode(PlaybackMode::Song);
    e.setLoop(true);
    e.play();

    std::atomic<bool> stop{false};
    std::atomic<long long> commands{0};
    std::atomic<long long> logLines{0};

    std::thread ui([&] {
        Rng r(42);
        int k = 0;
        while (!stop.load()) {
            switch (k++ % 16) {
            case 0: e.setBpm(40.0f + static_cast<float>(r.below(260))); break;
            case 1: e.trigger(r.below(6), 0.1f * static_cast<float>(1 + r.below(10))); break;
            case 2: e.commitSong(makeSong(k)); break;
            case 3: e.commitKit(makeKit(k)); break;
            case 4: {
                MixParams m;
                m.volume = 0.1f * static_cast<float>(r.below(15));
                m.pan = 0.2f * static_cast<float>(r.below(11) - 5);
                m.muted = r.below(5) == 0;
                m.soloed = r.below(9) == 0;
                e.setMix(r.below(6), m);
                break;
            }
            case 5: e.midiMessage(0x99, 36 + r.below(6), 1 + r.below(127), 0); break;
            case 6: if (r.below(4) == 0) e.play(r.below(3)); break;
            case 7: if (r.below(6) == 0) e.stop(r.below(2) == 0); break;
            case 8: e.setPatternSelection({r.below(3), r.below(3)}, r.below(2) == 0); break;
            case 9: e.setMode(r.below(2) == 0 ? PlaybackMode::Song : PlaybackMode::Pattern); break;
            case 10: e.setGroove(0.1f * static_cast<float>(r.below(10)), 0.1f * static_cast<float>(r.below(5)), 0.1f * static_cast<float>(r.below(5))); break;
            case 11: e.locate(r.below(1000)); break;
            case 12: e.setMetronome(r.below(2) == 0, 0.5f); break;
            case 13: { float m[64]; e.readMeters(m, 16); break; }
            case 14: { (void)e.transport(); (void)e.stats(); break; }
            default: e.collectGarbage(); break;
            }
            commands.fetch_add(1);
            if (k % 64 == 0) std::this_thread::sleep_for(std::chrono::microseconds(200));
        }
    });
    std::thread poller([&] {
        int level = 0;
        std::string tag, message;
        while (!stop.load()) {
            while (popLogMessage(level, tag, message)) logLines.fetch_add(1);
            std::this_thread::sleep_for(std::chrono::milliseconds(5));
        }
    });

    // Audio thread (this one): blocks of 192 frames, as fast as possible.
    std::vector<float> buf(192 * 2);
    const auto t0 = std::chrono::steady_clock::now();
    long long blocks = 0;
    bool finite = true;
    float peak = 0.0f;
    long long firstBad = -1;
    while (std::chrono::duration<double>(std::chrono::steady_clock::now() - t0).count() < seconds) {
        e.process(buf.data(), 192);
        for (float v : buf) {
            if (!std::isfinite(v)) {
                if (finite) firstBad = blocks;
                finite = false;
            } else {
                peak = std::max(peak, std::fabs(v));
            }
        }
        ++blocks;
    }
    stop.store(true);
    ui.join();
    poller.join();
    e.collectGarbage();
    CHECK(blocks > 50, "audio blocks rendered: %lld", blocks);
    CHECK(commands.load() > 100, "UI commands sent: %lld", commands.load());
    CHECK(finite, "output stays finite (first non-finite block: %lld)", firstBad);
    CHECK(peak <= 1.0001f, "output within the limiter (peak %f)", peak);
    std::printf("stress : %lld blocs audio, %lld commandes, %lld lignes de journal en %.1f s\n",
                blocks, commands.load(), logLines.load(), seconds);
}

int main(int argc, char** argv) {
    const std::string flac = argc > 1 ? argv[1] : "";
    const int iterations = argc > 2 ? std::atoi(argv[2]) : 400;
    const double seconds = argc > 3 ? std::atof(argv[3]) : 2.0;
    fuzzDecoders(flac, iterations);
    fuzzSampleEdits(iterations * 2);
    stressThreads(seconds);
    std::printf("%d checks, %d failures\n", g_checks, g_failures);
    return g_failures == 0 ? 0 : 1;
}
