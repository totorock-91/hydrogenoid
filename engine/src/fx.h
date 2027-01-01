// Hydrogenoid audio engine — per-track compressor and reverb, master limiter.
// Copyright (C) 2026 Hydrogenoid contributors. GPL-2.0-or-later.
#pragma once

#include <vector>

#include "common.h"
#include "kit.h"

namespace h2 {

// Feed-forward, stereo-linked peak compressor with a soft knee.
class Compressor {
public:
    void prepare(int sampleRate) {
        sampleRate_ = sampleRate;
        setParams(params_);
        envDb_ = 0.0f;
    }

    void setParams(const CompressorParams& p) {
        params_ = p;
        params_.ratio = clampv(p.ratio, 1.0f, 30.0f);
        params_.attackMs = clampv(p.attackMs, 0.05f, 500.0f);
        params_.releaseMs = clampv(p.releaseMs, 5.0f, 5000.0f);
        params_.kneeDb = clampv(p.kneeDb, 0.0f, 24.0f);
        attackCoeff_ = std::exp(-1.0f / (0.001f * params_.attackMs * static_cast<float>(sampleRate_)));
        releaseCoeff_ = std::exp(-1.0f / (0.001f * params_.releaseMs * static_cast<float>(sampleRate_)));
        makeup_ = dbToGain(params_.makeupDb);
    }

    void reset() { envDb_ = 0.0f; }

    // Processes in place; returns the deepest gain reduction (dB, <= 0).
    float process(float* l, float* r, int frames) {
        float deepest = 0.0f;
        const float t = params_.thresholdDb;
        const float k = params_.kneeDb;
        const float slope = 1.0f / params_.ratio - 1.0f;
        for (int i = 0; i < frames; ++i) {
            const float peak = std::max(std::fabs(l[i]), std::fabs(r[i]));
            float gr = 0.0f;
            if (peak > 1e-6f) {
                const float x = gainToDb(peak);
                const float over = x - t;
                if (k > 0.0f && 2.0f * std::fabs(over) <= k) {
                    const float a = over + 0.5f * k;
                    gr = slope * a * a / (2.0f * k);
                } else if (over > 0.0f) {
                    gr = slope * over;
                }
            }
            const float coeff = gr < envDb_ ? attackCoeff_ : releaseCoeff_;
            envDb_ = coeff * envDb_ + (1.0f - coeff) * gr;
            const float g = dbToGain(envDb_) * makeup_;
            l[i] *= g;
            r[i] *= g;
            deepest = std::min(deepest, envDb_);
        }
        return deepest;
    }

private:
    CompressorParams params_;
    int sampleRate_ = 48000;
    float attackCoeff_ = 0.0f, releaseCoeff_ = 0.0f;
    float envDb_ = 0.0f;
    float makeup_ = 1.0f;
};

// Schroeder/Moorer reverb (the classic public-domain "Freeverb" topology:
// 8 damped comb filters and 4 all-pass filters per channel), plus pre-delay.
class Reverb {
public:
    void prepare(int sampleRate) {
        sampleRate_ = sampleRate;
        const float scale = static_cast<float>(sampleRate) / 44100.0f;
        static const int kCombs[kNumCombs] = {1116, 1188, 1277, 1356, 1422, 1491, 1557, 1617};
        static const int kAllpasses[kNumAllpasses] = {556, 441, 341, 225};
        for (int c = 0; c < 2; ++c) {
            const int spread = c == 0 ? 0 : kStereoSpread;
            for (int i = 0; i < kNumCombs; ++i) {
                combs_[c][i].init(std::max(1, static_cast<int>((kCombs[i] + spread) * scale)));
            }
            for (int i = 0; i < kNumAllpasses; ++i) {
                allpasses_[c][i].init(std::max(1, static_cast<int>((kAllpasses[i] + spread) * scale)));
            }
        }
        preDelay_[0].assign(static_cast<size_t>(sampleRate / 5) + 1, 0.0f);   // up to 200 ms
        preDelay_[1].assign(preDelay_[0].size(), 0.0f);
        preDelayPos_ = 0;
        setParams(params_);
    }

    void setParams(const ReverbParams& p) {
        params_ = p;
        const float room = clampv(p.roomSize, 0.0f, 1.0f) * 0.28f + 0.7f;
        const float damp = clampv(p.damping, 0.0f, 1.0f) * 0.4f;
        for (int c = 0; c < 2; ++c) {
            for (auto& comb : combs_[c]) {
                comb.feedback = room;
                comb.damp1 = damp;
                comb.damp2 = 1.0f - damp;
            }
        }
        const float wet = clampv(p.wet, 0.0f, 1.0f) * 3.0f;
        const float width = clampv(p.width, 0.0f, 1.0f);
        wet1_ = wet * (width * 0.5f + 0.5f);
        wet2_ = wet * ((1.0f - width) * 0.5f);
        dry_ = clampv(p.dry, 0.0f, 1.0f);
        preDelayFrames_ = clampv(static_cast<int>(p.preDelayMs * 0.001f * static_cast<float>(sampleRate_)), 0,
                                 static_cast<int>(preDelay_[0].size()) - 1);
        // Tail length: time for the comb feedback to decay by 60 dB.
        const float longest = 1617.0f * static_cast<float>(sampleRate_) / 44100.0f;
        tailFrames_ = static_cast<int>(longest * (-3.0f / std::log10(std::max(room, 0.01f)))) + preDelayFrames_;
    }

    void reset() {
        for (int c = 0; c < 2; ++c) {
            for (auto& comb : combs_[c]) comb.clear();
            for (auto& ap : allpasses_[c]) ap.clear();
            std::fill(preDelay_[c].begin(), preDelay_[c].end(), 0.0f);
        }
    }

    int tailFrames() const { return tailFrames_; }

    void process(float* l, float* r, int frames) {
        const int pdSize = static_cast<int>(preDelay_[0].size());
        for (int i = 0; i < frames; ++i) {
            // Fed even without pre-delay: left aside at 0, the line kept the sound of that moment, and
            // played it back through the reverb as soon as the pre-delay was raised again.
            const int readPos = (preDelayPos_ - preDelayFrames_ + pdSize) % pdSize;
            preDelay_[0][preDelayPos_] = l[i];
            preDelay_[1][preDelayPos_] = r[i];
            const float input = (preDelay_[0][readPos] + preDelay_[1][readPos]) * kFixedGain;
            preDelayPos_ = (preDelayPos_ + 1) % pdSize;
            float outL = 0.0f, outR = 0.0f;
            for (int c = 0; c < kNumCombs; ++c) {
                outL += combs_[0][c].process(input);
                outR += combs_[1][c].process(input);
            }
            for (int a = 0; a < kNumAllpasses; ++a) {
                outL = allpasses_[0][a].process(outL);
                outR = allpasses_[1][a].process(outR);
            }
            l[i] = outL * wet1_ + outR * wet2_ + l[i] * dry_;
            r[i] = outR * wet1_ + outL * wet2_ + r[i] * dry_;
        }
    }

private:
    static constexpr int kNumCombs = 8;
    static constexpr int kNumAllpasses = 4;
    static constexpr int kStereoSpread = 23;
    static constexpr float kFixedGain = 0.015f;

    struct Comb {
        std::vector<float> buffer;
        int pos = 0;
        float feedback = 0.84f, damp1 = 0.2f, damp2 = 0.8f, store = 0.0f;
        void init(int size) { buffer.assign(static_cast<size_t>(size), 0.0f); pos = 0; store = 0.0f; }
        void clear() { std::fill(buffer.begin(), buffer.end(), 0.0f); store = 0.0f; }
        inline float process(float in) {
            const float out = buffer[pos];
            store = out * damp2 + store * damp1;
            buffer[pos] = in + store * feedback;
            if (++pos >= static_cast<int>(buffer.size())) pos = 0;
            return out;
        }
    };

    struct Allpass {
        std::vector<float> buffer;
        int pos = 0;
        void init(int size) { buffer.assign(static_cast<size_t>(size), 0.0f); pos = 0; }
        void clear() { std::fill(buffer.begin(), buffer.end(), 0.0f); }
        inline float process(float in) {
            const float buffered = buffer[pos];
            const float out = buffered - in;
            buffer[pos] = in + buffered * 0.5f;
            if (++pos >= static_cast<int>(buffer.size())) pos = 0;
            return out;
        }
    };

    Comb combs_[2][kNumCombs];
    Allpass allpasses_[2][kNumAllpasses];
    std::vector<float> preDelay_[2];
    int preDelayPos_ = 0;
    int preDelayFrames_ = 0;
    ReverbParams params_;
    int sampleRate_ = 48000;
    float wet1_ = 0.0f, wet2_ = 0.0f, dry_ = 1.0f;
    int tailFrames_ = 0;
};

// Gentle master protection: transparent below the threshold, then a smooth
// curve that never exceeds full scale.
inline float softLimit(float x) {
    constexpr float kThreshold = 0.89f;   // about -1 dBFS
    const float a = std::fabs(x);
    if (a <= kThreshold) return x;
    const float over = (a - kThreshold) / (1.0f - kThreshold);
    const float shaped = kThreshold + (1.0f - kThreshold) * std::tanh(over);
    return x < 0.0f ? -shaped : shaped;
}

} // namespace h2
