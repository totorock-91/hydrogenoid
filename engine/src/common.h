// Hydrogenoid audio engine — shared helpers.
// Copyright (C) 2026 Hydrogenoid contributors. GPL-2.0-or-later.
#pragma once

#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstdint>
#include <cstring>

#if defined(__SSE__) || defined(__x86_64__) || defined(_M_X64) || defined(_M_IX86)
#include <xmmintrin.h>
#define H2_FTZ_SSE 1
#endif

namespace h2 {

// Hydrogen resolution: 48 ticks per quarter note, a 4/4 bar is 192 ticks.
constexpr int kTicksPerQuarter = 48;
constexpr int kTicksPerBar44 = 192;

constexpr int kMaxInstruments = 128;
constexpr int kMaxComponents = 8;
constexpr int kMaxLayers = 32;
constexpr int kMaxVoices = 128;
constexpr int kMaxBlock = 512;           // internal processing block (frames)
constexpr int kNoteQueueCapacity = 8192;

// Hydrogen constants (AudioEngine.h, Note.cpp).
constexpr float kLeadLagTicks = 5.0f;
constexpr int kMaxTimeHumanizeFrames = 2000;
constexpr float kHumanizeVelocitySD = 0.2f;
constexpr float kHumanizeTimingSD = 0.3f;
constexpr float kHumanizePitchSD = 0.4f;

inline float dbToGain(float db) { return std::pow(10.0f, db * 0.05f); }
inline float gainToDb(float g) { return 20.0f * std::log10(std::max(g, 1e-9f)); }

template <typename T>
inline T clampv(T v, T lo, T hi) { return v < lo ? lo : (v > hi ? hi : v); }

// Hydrogen: pitch in semitones -> playback rate factor.
inline double pitchToFactor(double semitones) { return std::pow(2.0, semitones / 12.0); }

// Interpolation of transposed or resampled notes: Hydrogen's five modes (Sampler.cpp,
// Interpolation.h), same formulas; Linear is Hydrogen's default.
enum class Interpolation : int {
    Linear = 0,
    Cosine = 1,
    Third = 2,
    Cubic = 3,
    Hermite = 4,
};

// Hydrogen's step: pitch factor computed in double then stored in a float, times the
// sample rate ratio in float (Sampler::renderNoteResample).
inline double hydrogenStep(double semitones, int sampleRate, int outputRate) {
    float step = static_cast<float>(std::pow(1.0594630943593, semitones));
    step *= static_cast<float>(sampleRate) / static_cast<float>(outputRate);
    return static_cast<double>(step);
}

// Small, fast, deterministic PRNG (xorshift64*), usable on the audio thread.
class Random {
public:
    explicit Random(uint64_t seed = 0x9E3779B97F4A7C15ull) : state_(seed ? seed : 1) {}
    void seed(uint64_t s) { state_ = s ? s : 1; hasSpare_ = false; }
    uint64_t next() {
        state_ ^= state_ >> 12;
        state_ ^= state_ << 25;
        state_ ^= state_ >> 27;
        return state_ * 2685821657736338717ull;
    }
    // Uniform in [0, 1).
    float uniform() { return static_cast<float>((next() >> 40) * (1.0 / 16777216.0)); }
    // Gaussian with mean 0 and the given standard deviation (Box-Muller).
    float gaussian(float sd) {
        if (hasSpare_) {
            hasSpare_ = false;
            return spare_ * sd;
        }
        float u, v, s;
        do {
            u = uniform() * 2.0f - 1.0f;
            v = uniform() * 2.0f - 1.0f;
            s = u * u + v * v;
        } while (s >= 1.0f || s == 0.0f);
        const float m = std::sqrt(-2.0f * std::log(s) / s);
        spare_ = v * m;
        hasSpare_ = true;
        return u * m * sd;
    }

private:
    uint64_t state_;
    float spare_ = 0.0f;
    bool hasSpare_ = false;
};

// Hydrogen's default pan law (RATIO_STRAIGHT_POLYGONAL): pan in [-1, 1].
inline void panGains(float pan, float& left, float& right) {
    pan = clampv(pan, -1.0f, 1.0f);
    left = pan <= 0.0f ? 1.0f : 1.0f - pan;
    right = pan >= 0.0f ? 1.0f : 1.0f + pan;
}

// Hydrogen "matryoshka" pan: the note pan moves inside the range left
// around the instrument pan.
inline float combinedPan(float instrumentPan, float notePan) {
    return instrumentPan + notePan * (1.0f - std::fabs(instrumentPan));
}

// Flush-to-zero / denormals-are-zero for the current thread while in scope.
// Decaying reverb, filter and envelope tails otherwise produce denormal floats,
// which are dozens of times slower on x86 (CPU spikes, crackles). The previous
// mode is restored on exit; the cost is a couple of instructions per block.
class ScopedNoDenormals {
public:
    ScopedNoDenormals() {
#if defined(H2_FTZ_SSE)
        saved_ = _mm_getcsr();
        _mm_setcsr(static_cast<unsigned int>(saved_) | 0x8040u);   // FTZ (bit 15) | DAZ (bit 6)
#elif defined(__aarch64__)
        uint64_t fpcr;
        __asm__ __volatile__("mrs %0, fpcr" : "=r"(fpcr));
        saved_ = fpcr;
        fpcr |= (1ull << 24);   // FZ
        __asm__ __volatile__("msr fpcr, %0" : : "r"(fpcr));
#elif defined(__arm__) && defined(__ARM_FP)
        uint32_t fpscr;
        __asm__ __volatile__("vmrs %0, fpscr" : "=r"(fpscr));
        saved_ = fpscr;
        fpscr |= (1u << 24);   // FZ
        __asm__ __volatile__("vmsr fpscr, %0" : : "r"(fpscr));
#endif
    }
    ~ScopedNoDenormals() {
#if defined(H2_FTZ_SSE)
        _mm_setcsr(static_cast<unsigned int>(saved_));
#elif defined(__aarch64__)
        __asm__ __volatile__("msr fpcr, %0" : : "r"(saved_));
#elif defined(__arm__) && defined(__ARM_FP)
        __asm__ __volatile__("vmsr fpscr, %0" : : "r"(static_cast<uint32_t>(saved_)));
#endif
    }
    ScopedNoDenormals(const ScopedNoDenormals&) = delete;
    ScopedNoDenormals& operator=(const ScopedNoDenormals&) = delete;

private:
    uint64_t saved_ = 0;
};

// Atomic float helpers (lock-free on all supported targets).
using AtomicFloat = std::atomic<float>;

inline void atomicMax(AtomicFloat& a, float v) {
    float cur = a.load(std::memory_order_relaxed);
    while (v > cur && !a.compare_exchange_weak(cur, v, std::memory_order_relaxed)) {
    }
}

} // namespace h2
