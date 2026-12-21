// Hydrogenoid audio engine — decoded samples and the sample cache.
// Copyright (C) 2026 Hydrogenoid contributors. GPL-2.0-or-later.
#pragma once

#include <cstdint>
#include <map>
#include <memory>
#include <mutex>
#include <string>
#include <utility>
#include <vector>

namespace h2 {

// A decoded sample, kept at its original sample rate (resampling happens at
// playback time together with pitch shifting). Mono samples only fill the left
// channel.
//
// 16-bit sources (most drum kits) stay 16-bit in memory (`left16`/`right16`,
// half the memory of floats) and are converted while playing with the same
// factor dr_wav uses (1/32768): playback is bit-identical. Other sources
// (24/32-bit, float, Vorbis, 8-bit WAV) are stored as floats (`left`/`right`).
struct Sample {
    std::vector<float> left;
    std::vector<float> right;      // empty for mono samples
    std::vector<int16_t> left16;
    std::vector<int16_t> right16;  // empty for mono samples
    int frames = 0;
    int sampleRate = 44100;
    std::string path;

    static constexpr float kInt16Scale = 0.000030517578125f;   // 1/32768, as dr_wav

    bool is16() const { return !left16.empty(); }
    bool isStereo() const { return is16() ? !right16.empty() : !right.empty(); }
    const float* dataL() const { return left.data(); }
    const float* dataR() const { return !right.empty() ? right.data() : left.data(); }
    const int16_t* data16L() const { return left16.data(); }
    const int16_t* data16R() const { return !right16.empty() ? right16.data() : left16.data(); }
    // Memory used by the sample data.
    size_t bytes() const {
        return (left.size() + right.size()) * sizeof(float) + (left16.size() + right16.size()) * sizeof(int16_t);
    }
    // One channel as floats (0 = left, 1 = right), whatever the storage. Not for the audio thread.
    std::vector<float> channel(int ch) const;
};

enum class SampleLoadError {
    None = 0,
    NotFound = 1,
    UnsupportedFormat = 2,
    DecodeFailed = 3,
};

// Decodes WAV/AIFF/W64 (dr_wav), FLAC (dr_flac) and Ogg Vorbis (stb_vorbis).
// The format is detected from the file content, not its extension.
std::shared_ptr<Sample> loadSampleFile(const std::string& path, SampleLoadError* error);
// Same from bytes already in memory ([name] only for the log). Never throws, never
// reads outside [bytes], whatever their content (fuzzed by the engine tests).
std::shared_ptr<Sample> loadSampleFromMemory(const std::vector<unsigned char>& bytes, const std::string& name,
                                             SampleLoadError* error);

// Sample editor settings of a song layer (Hydrogen's Sample::Loops and envelopes, stored
// when <ismodified> is true). Applied once, at load time, like Hydrogen 1.2 (Sample::load).
struct SampleEdits {
    int mode = 0;          // 0 forward, 1 reverse, 2 ping-pong
    int startFrame = 0;
    int loopFrame = 0;
    int endFrame = 0;
    int loops = 0;
    // Points (position 0..841, value): volume 0 = full .. 91 = silent; pan 0 = left .. 90 = right.
    std::vector<std::pair<int, int>> volume;
    std::vector<std::pair<int, int>> pan;
};

// New sample with the edits applied (Hydrogen's apply_loops, apply_velocity, apply_pan),
// or nullptr when there is nothing to change. [warning] receives the reason why the loop
// settings were ignored, if they were (same checks as Hydrogen).
std::shared_ptr<Sample> applySampleEdits(const Sample& in, const SampleEdits& edits, std::string* warning);

// Decoded samples shared between kits, songs and offline renders. Only used
// from non real-time threads.
class SampleCache {
public:
    std::shared_ptr<Sample> get(const std::string& path, SampleLoadError* error);
    void purgeUnused();

private:
    std::mutex mutex_;
    std::map<std::string, std::weak_ptr<Sample>> cache_;
};

} // namespace h2
