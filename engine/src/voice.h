// Hydrogenoid audio engine — a playing note (one per instrument component).
// The envelope, filter, pan and gain staging follow Hydrogen 1.2's Sampler so
// that songs sound the same as on the desktop.
// Copyright (C) 2026 Hydrogenoid contributors. GPL-2.0-or-later.
#pragma once

#include <cmath>

#include "common.h"
#include "sample.h"

namespace h2 {

// Hydrogen's exponential ADSR (Basics/Adsr.cpp), evaluated per output frame.
// Times are expressed in frames of the sample (Hydrogen units) and advance by
// `step` sample frames per output frame.
class Adsr {
public:
    enum class State { Attack, Decay, Sustain, Release, Idle };

    void start(float attack, float decay, float sustain, float release, float step) {
        attack_ = clampv(attack, 0.0f, 100000.0f);
        decay_ = clampv(decay, 0.0f, 100000.0f);
        sustain_ = clampv(sustain, 0.0f, 1.0f);
        release_ = clampv(release, 256.0f, 100256.0f);
        step_ = step > 0.0f ? step : 1.0f;
        enter(State::Attack);
    }

    float next() {
        switch (state_) {
        case State::Attack:
            if (framesInState_ >= attack_) {
                enter(State::Decay);
                return next();
            }
            value_ = kAttackInit - q_;
            q_ *= factor_;
            framesInState_ += step_;
            return value_;
        case State::Decay:
            if (framesInState_ >= decay_) {
                enter(State::Sustain);
                return next();
            }
            value_ = (q_ - kDecayXOffset) * (1.0f - sustain_) + sustain_;
            q_ *= factor_;
            framesInState_ += step_;
            return value_;
        case State::Sustain:
            value_ = sustain_;
            return value_;
        case State::Release:
            if (framesInState_ >= release_) {
                enter(State::Idle);
                return 0.0f;
            }
            value_ = (q_ - kDecayXOffset) * releaseValue_;
            q_ *= factor_;
            framesInState_ += step_;
            return value_;
        case State::Idle:
        default:
            value_ = 0.0f;
            return 0.0f;
        }
    }

    void release() {
        if (state_ == State::Idle || state_ == State::Release) return;
        releaseValue_ = value_;
        enter(State::Release);
    }

    State state() const { return state_; }
    bool idle() const { return state_ == State::Idle; }

private:
    static constexpr float kAttackExponent = 0.038515241777294117f;
    static constexpr float kAttackInit = 1.039835771720117430f;
    static constexpr float kDecayExponent = 0.044796211247505179f;
    static constexpr float kDecayInit = 1.046934808452493870f;
    static constexpr float kDecayXOffset = 0.046934663351557632f;

    void enter(State s) {
        state_ = s;
        framesInState_ = 0.0f;
        switch (s) {
        case State::Attack:
            q_ = kAttackInit;
            factor_ = attack_ > 0.0f ? std::pow(kAttackExponent, step_ / attack_) : 1.0f;
            value_ = 0.0f;
            break;
        case State::Decay:
            q_ = kDecayInit;
            factor_ = decay_ > 0.0f ? std::pow(kDecayExponent, step_ / decay_) : 1.0f;
            break;
        case State::Release:
            q_ = kDecayInit;
            factor_ = std::pow(kDecayExponent, step_ / release_);
            break;
        default:
            break;
        }
    }

    State state_ = State::Idle;
    float attack_ = 0.0f, decay_ = 0.0f, sustain_ = 1.0f, release_ = 1000.0f;
    float step_ = 1.0f;
    float framesInState_ = 0.0f;
    float q_ = kAttackInit;
    float factor_ = 1.0f;
    float value_ = 0.0f;
    float releaseValue_ = 0.0f;
};

struct Voice {
    bool active = false;
    int instrument = -1;
    int component = 0;
    long long age = 0;               // start order, for voice stealing
    const Sample* sample = nullptr;
    double position = 0.0;           // in sample frames
    double step = 1.0;               // sample frames per output frame
    Interpolation interpolation = Interpolation::Linear;
    float gainL = 0.0f, gainR = 0.0f;  // recomputed each block from baseGain, pans
    float baseGain = 1.0f;             // velocity * layer * instrument * component gains
    float notePan = 0.0f;
    int startOffset = 0;             // frames to wait in the current block
    long long lengthFrames = -1;     // custom note length (output frames), -1 = whole sample
    long long playedFrames = 0;
    Adsr adsr;
    bool filterActive = false;
    float cutoff = 1.0f, resonance = 0.0f;
    float lpL = 0.0f, lpR = 0.0f, bpL = 0.0f, bpR = 0.0f;

    // Renders up to `frames` frames, adding into the instrument bus.
    // Returns false once the voice is finished.
    bool render(float* busL, float* busR, int frames) {
        if (!active) return false;
        int begin = 0;
        if (startOffset > 0) {
            if (startOffset >= frames) {
                startOffset -= frames;
                return true;
            }
            begin = startOffset;
            startOffset = 0;
        }

        // 16-bit samples are read as integers (half the memory), others as floats.
        if (sample->is16()) return renderFrom(sample->data16L(), sample->data16R(), busL, busR, begin, frames);
        return renderFrom(sample->dataL(), sample->dataR(), busL, busR, begin, frames);
    }

private:
    static inline float toFloat(float x) { return x; }
    static inline float toFloat(int16_t x) { return x * Sample::kInt16Scale; }

    template <typename T>
    bool renderFrom(const T* dl, const T* dr, float* busL, float* busR, int begin, int frames) {
        const int n = sample->frames;
        const bool exact = step == 1.0;

        for (int i = begin; i < frames; ++i) {
            if (lengthFrames >= 0 && playedFrames >= lengthFrames &&
                adsr.state() != Adsr::State::Release && !adsr.idle()) {
                adsr.release();
            }

            float l = 0.0f, r = 0.0f;
            const bool inSample = position < static_cast<double>(n);
            if (inSample) {
                const int p = static_cast<int>(position);
                if (exact) {
                    l = toFloat(dl[p]);
                    r = toFloat(dr[p]);
                } else {
                    const double mu = position - p;
                    l = interpolate(dl, p, n, mu);
                    r = (dr == dl) ? l : interpolate(dr, p, n, mu);
                }
            } else if (!(filterActive && filterRinging())) {
                active = false;
                return false;
            }

            const float env = adsr.next();
            l *= env;
            r *= env;

            if (filterActive) {
                // Hydrogen's resonant low-pass (Note::compute_lr_values).
                bpL = resonance * bpL + cutoff * (l - lpL);
                lpL += cutoff * bpL;
                bpR = resonance * bpR + cutoff * (r - lpR);
                lpR += cutoff * bpR;
                l = lpL;
                r = lpR;
            }

            busL[i] += l * gainL;
            busR[i] += r * gainR;

            position += step;
            ++playedFrames;
            if (adsr.idle()) {
                active = false;
                return false;
            }
        }
        return true;
    }

    bool filterRinging() const {
        const float limit = 0.001f;
        return std::fabs(lpL) > limit || std::fabs(lpR) > limit || std::fabs(bpL) > limit ||
               std::fabs(bpR) > limit;
    }

    // Hydrogen's interpolations (Interpolation.h), with its zero padding at the edges of the
    // sample and its mix of float and double: identical results, not only close ones.
    template <typename T>
    inline float interpolate(const T* d, int p, int n, double mu) const {
        const float y0 = p >= 1 ? toFloat(d[p - 1]) : 0.0f;
        const float y1 = toFloat(d[p]);
        const float y2 = p + 1 < n ? toFloat(d[p + 1]) : 0.0f;
        const float y3 = p + 2 < n ? toFloat(d[p + 2]) : 0.0f;
        switch (interpolation) {
        case Interpolation::Cosine: {
            const double mu2 = (1 - std::cos(mu * 3.14159)) / 2;
            return static_cast<float>(y1 * (1 - mu2) + y2 * mu2);
        }
        case Interpolation::Third: {
            const float c0 = y1;
            const float c1 = 0.5f * (y2 - y0);
            const float c3 = 1.5f * (y1 - y2) + 0.5f * (y3 - y0);
            const float c2 = y0 - y1 + c1 - c3;
            return static_cast<float>(((c3 * mu + c2) * mu + c1) * mu + c0);
        }
        case Interpolation::Cubic: {
            const double mu2 = mu * mu;
            const double a0 = y3 - y2 - y0 + y1;
            const double a1 = y0 - y1 - a0;
            const double a2 = y2 - y0;
            const double a3 = y1;
            return static_cast<float>(a0 * mu * mu2 + a1 * mu2 + a2 * mu + a3);
        }
        case Interpolation::Hermite: {
            const double mu2 = mu * mu;
            const double a0 = -0.5 * y0 + 1.5 * y1 - 1.5 * y2 + 0.5 * y3;
            const double a1 = y0 - 2.5 * y1 + 2 * y2 - 0.5 * y3;
            const double a2 = -0.5 * y0 + 0.5 * y2;
            const double a3 = y1;
            return static_cast<float>(a0 * mu * mu2 + a1 * mu2 + a2 * mu + a3);
        }
        case Interpolation::Linear:
        default:
            return static_cast<float>(y1 * (1 - mu) + y2 * mu);
        }
    }
};

} // namespace h2
