// Hydrogenoid audio engine — sample decoding.
// Copyright (C) 2026 Hydrogenoid contributors. GPL-2.0-or-later.
#include "sample.h"

#include <algorithm>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <memory>
#include <new>

#include "../third_party/dr_flac.h"
#include "../third_party/dr_wav.h"

#define STB_VORBIS_HEADER_ONLY
#include "../third_party/stb_vorbis.c"

#ifdef _WIN32
#include <windows.h>
#endif

namespace h2 {
namespace {

FILE* openUtf8(const std::string& path) {
#ifdef _WIN32
    const int len = MultiByteToWideChar(CP_UTF8, 0, path.c_str(), -1, nullptr, 0);
    if (len <= 0) return nullptr;
    std::wstring wide(static_cast<size_t>(len), L'\0');
    MultiByteToWideChar(CP_UTF8, 0, path.c_str(), -1, &wide[0], len);
    return _wfopen(wide.c_str(), L"rb");
#else
    return std::fopen(path.c_str(), "rb");
#endif
}

bool readWholeFile(const std::string& path, std::vector<unsigned char>& out) {
    FILE* f = openUtf8(path);
    if (f == nullptr) return false;
    std::fseek(f, 0, SEEK_END);
    const long size = std::ftell(f);
    std::fseek(f, 0, SEEK_SET);
    if (size <= 0) {
        std::fclose(f);
        return false;
    }
    out.resize(static_cast<size_t>(size));
    const size_t read = std::fread(out.data(), 1, out.size(), f);
    std::fclose(f);
    return read == out.size();
}

// A damaged Ogg file may announce a rate beyond the range of an int: read as negative, it played the
// sample backwards from its start, out of its memory.
bool validRate(unsigned rate) { return rate > 0 && rate <= 0x7FFFFFFFu; }

// A damaged float WAV may hold NaN, infinities or absurd values (full scale is 1): a single one made the whole
// output invalid, every instrument included, and kept ringing in the reverb. Silence instead.
inline float audible(float v) { return std::fabs(v) <= 1e4f ? v : 0.0f; }   // NaN: false

// Splits interleaved frames into left/right planes (first two channels only).
std::shared_ptr<Sample> fromInterleaved(const float* data, uint64_t frames, unsigned channels,
                                        unsigned rate, const std::string& path) {
    if (data == nullptr || frames == 0 || channels == 0 || !validRate(rate)) return nullptr;
    auto sample = std::make_shared<Sample>();
    sample->frames = static_cast<int>(frames);
    sample->sampleRate = static_cast<int>(rate);
    sample->path = path;
    sample->left.resize(frames);
    if (channels >= 2) sample->right.resize(frames);
    for (uint64_t i = 0; i < frames; ++i) {
        sample->left[i] = audible(data[i * channels]);
        if (channels >= 2) sample->right[i] = audible(data[i * channels + 1]);
    }
    // A stereo file with identical channels is stored as mono (half the work).
    if (channels >= 2 && std::memcmp(sample->left.data(), sample->right.data(),
                                     frames * sizeof(float)) == 0) {
        sample->right.clear();
        sample->right.shrink_to_fit();
    }
    return sample;
}

// Splits interleaved 16-bit frames into left/right planes, kept as 16-bit.
std::shared_ptr<Sample> fromInterleaved16(const int16_t* data, uint64_t frames, unsigned channels,
                                          unsigned rate, const std::string& path) {
    if (data == nullptr || frames == 0 || channels == 0 || !validRate(rate)) return nullptr;
    auto sample = std::make_shared<Sample>();
    sample->frames = static_cast<int>(frames);
    sample->sampleRate = static_cast<int>(rate);
    sample->path = path;
    sample->left16.resize(frames);
    if (channels >= 2) sample->right16.resize(frames);
    for (uint64_t i = 0; i < frames; ++i) {
        sample->left16[i] = data[i * channels];
        if (channels >= 2) sample->right16[i] = data[i * channels + 1];
    }
    if (channels >= 2 && std::memcmp(sample->left16.data(), sample->right16.data(),
                                     frames * sizeof(int16_t)) == 0) {
        sample->right16.clear();
        sample->right16.shrink_to_fit();
    }
    return sample;
}

// Reads the interleaved frames of a file whose header announces [frames] of them. A damaged header may
// announce hours of sound in a few bytes: memory follows what is really decoded. Reserved from the
// announcement alone, it took several GiB at once, and the app was killed.
template <typename T, typename Read>
std::vector<T> readFrames(uint64_t frames, unsigned channels, size_t fileBytes, Read read) {
    constexpr uint64_t kChunk = 16384;
    std::vector<T> data;
    // Enough at once for any usual file (FLAC halves the size); beyond, the vector grows by itself.
    data.reserve(static_cast<size_t>(std::min<uint64_t>(frames * channels, static_cast<uint64_t>(fileBytes) * 4)));
    uint64_t done = 0;
    while (done < frames) {
        const uint64_t want = std::min(kChunk, frames - done);
        data.resize(static_cast<size_t>((done + want) * channels));
        const uint64_t got = read(want, data.data() + done * channels);
        done += got;
        if (got < want) break;
    }
    data.resize(static_cast<size_t>(done * channels));
    return data;
}

std::shared_ptr<Sample> decodeWav(const std::vector<unsigned char>& bytes, const std::string& path) {
    drwav wav;
    if (!drwav_init_memory(&wav, bytes.data(), bytes.size(), nullptr)) return nullptr;
    const unsigned channels = wav.channels;
    const unsigned rate = wav.sampleRate;
    const drwav_uint64 frames = wav.totalPCMFrameCount;
    std::shared_ptr<Sample> sample;
    if (channels > 0 && frames > 0 && frames < (1ull << 31) / channels) {
        if (wav.translatedFormatTag == DR_WAVE_FORMAT_PCM && wav.bitsPerSample == 16) {
            const auto data = readFrames<int16_t>(frames, channels, bytes.size(), [&](uint64_t n, int16_t* out) {
                return drwav_read_pcm_frames_s16(&wav, n, out);
            });
            sample = fromInterleaved16(data.data(), data.size() / channels, channels, rate, path);
        } else {
            const auto data = readFrames<float>(frames, channels, bytes.size(), [&](uint64_t n, float* out) {
                return drwav_read_pcm_frames_f32(&wav, n, out);
            });
            sample = fromInterleaved(data.data(), data.size() / channels, channels, rate, path);
        }
    }
    drwav_uninit(&wav);
    return sample;
}

std::shared_ptr<Sample> decodeFlac(const std::vector<unsigned char>& bytes, const std::string& path) {
    drflac* flac = drflac_open_memory(bytes.data(), bytes.size(), nullptr);
    if (flac == nullptr) return nullptr;
    const unsigned channels = flac->channels;
    const unsigned rate = flac->sampleRate;
    const drflac_uint64 frames = flac->totalPCMFrameCount;
    std::shared_ptr<Sample> sample;
    if (channels > 0 && frames > 0 && frames < (1ull << 31) / channels) {
        // Up to 16 bits, dr_flac's float output is the integer scaled by a power
        // of two: keeping 16-bit integers gives exactly the same values.
        if (flac->bitsPerSample <= 16) {
            const auto data = readFrames<int16_t>(frames, channels, bytes.size(), [&](uint64_t n, int16_t* out) {
                return drflac_read_pcm_frames_s16(flac, n, out);
            });
            sample = fromInterleaved16(data.data(), data.size() / channels, channels, rate, path);
        } else {
            const auto data = readFrames<float>(frames, channels, bytes.size(), [&](uint64_t n, float* out) {
                return drflac_read_pcm_frames_f32(flac, n, out);
            });
            sample = fromInterleaved(data.data(), data.size() / channels, channels, rate, path);
        }
    }
    drflac_close(flac);
    return sample;
}

std::shared_ptr<Sample> decodeVorbis(const std::vector<unsigned char>& bytes, const std::string& path) {
    // The decoder takes its memory from this block only: a few damaged bytes made it ask for 2 GiB, and
    // several seconds. Usual files need less than 1 MiB; untouched pages cost nothing.
    constexpr int kWorkBytes = 32 << 20;
    const std::unique_ptr<char[]> work(new char[kWorkBytes]);
    const stb_vorbis_alloc memory{work.get(), kWorkBytes};
    int error = 0;
    stb_vorbis* vorbis = stb_vorbis_open_memory(bytes.data(), static_cast<int>(bytes.size()), &error, &memory);
    if (vorbis == nullptr) return nullptr;
    const stb_vorbis_info info = stb_vorbis_get_info(vorbis);
    const int channels = info.channels;
    std::vector<float> interleaved;
    std::vector<float> chunk(4096 * static_cast<size_t>(std::max(channels, 1)));
    while (channels > 0) {
        const int got = stb_vorbis_get_samples_float_interleaved(
            vorbis, channels, chunk.data(), static_cast<int>(chunk.size()));
        if (got <= 0) break;
        interleaved.insert(interleaved.end(), chunk.begin(),
                           chunk.begin() + static_cast<long>(got) * channels);
    }
    stb_vorbis_close(vorbis);
    if (channels <= 0) return nullptr;
    return fromInterleaved(interleaved.data(), interleaved.size() / channels,
                           static_cast<unsigned>(channels), info.sample_rate, path);
}

} // namespace

std::vector<float> Sample::channel(int ch) const {
    std::vector<float> out(static_cast<size_t>(std::max(frames, 0)));
    if (is16()) {
        const int16_t* d = ch == 0 ? data16L() : data16R();
        for (size_t i = 0; i < out.size(); ++i) out[i] = d[i] * kInt16Scale;
    } else if (!left.empty()) {
        const float* d = ch == 0 ? dataL() : dataR();
        std::copy(d, d + out.size(), out.begin());
    }
    return out;
}

std::shared_ptr<Sample> loadSampleFile(const std::string& path, SampleLoadError* error) {
    std::vector<unsigned char> bytes;
    if (!readWholeFile(path, bytes)) {
        if (error != nullptr) *error = SampleLoadError::NotFound;
        return nullptr;
    }
    return loadSampleFromMemory(bytes, path, error);
}

std::shared_ptr<Sample> loadSampleFromMemory(const std::vector<unsigned char>& bytes, const std::string& path,
                                             SampleLoadError* error) {
    auto setError = [&](SampleLoadError e) {
        if (error != nullptr) *error = e;
    };
    if (bytes.size() < 12) {
        setError(SampleLoadError::UnsupportedFormat);
        return nullptr;
    }

    std::shared_ptr<Sample> sample;
    const char* magic = reinterpret_cast<const char*>(bytes.data());
    // A sound too big for the memory left is refused like an unreadable one: an exception would
    // go through JNI and stop the app.
    try {
        if (std::memcmp(magic, "fLaC", 4) == 0) {
            sample = decodeFlac(bytes, path);
        } else if (std::memcmp(magic, "OggS", 4) == 0) {
            sample = decodeVorbis(bytes, path);
        } else if (std::memcmp(magic, "RIFF", 4) == 0 || std::memcmp(magic, "RIFX", 4) == 0 ||
                   std::memcmp(magic, "RF64", 4) == 0 || std::memcmp(magic, "FORM", 4) == 0 ||
                   std::memcmp(magic, "riff", 4) == 0) {
            sample = decodeWav(bytes, path);
        } else {
            setError(SampleLoadError::UnsupportedFormat);
            return nullptr;
        }
    } catch (const std::bad_alloc&) {
        sample = nullptr;
    }

    if (sample == nullptr) {
        setError(SampleLoadError::DecodeFailed);
        return nullptr;
    }
    setError(SampleLoadError::None);
    return sample;
}

std::shared_ptr<Sample> SampleCache::get(const std::string& path, SampleLoadError* error) {
    {
        std::lock_guard<std::mutex> lock(mutex_);
        auto it = cache_.find(path);
        if (it != cache_.end()) {
            if (auto cached = it->second.lock()) {
                if (error != nullptr) *error = SampleLoadError::None;
                return cached;
            }
        }
    }
    auto sample = loadSampleFile(path, error);
    if (sample != nullptr) {
        std::lock_guard<std::mutex> lock(mutex_);
        cache_[path] = sample;
    }
    return sample;
}

void SampleCache::purgeUnused() {
    std::lock_guard<std::mutex> lock(mutex_);
    for (auto it = cache_.begin(); it != cache_.end();) {
        if (it->second.expired()) {
            it = cache_.erase(it);
        } else {
            ++it;
        }
    }
}

// ---------------------------------------------------------------------------
// Sample editor settings (Hydrogen 1.2.7, Sample.cpp)
// ---------------------------------------------------------------------------

std::shared_ptr<Sample> applySampleEdits(const Sample& in, const SampleEdits& e, std::string* warning) {
    const bool loopsSet = e.startFrame != 0 || e.loopFrame != 0 || e.endFrame != 0 || e.loops != 0;
    // Mode inconnu : en avant (Sample::parse_loop_mode d'Hydrogen).
    const int mode = (e.mode == 1 || e.mode == 2) ? e.mode : 0;
    if (!loopsSet && e.volume.empty() && e.pan.empty()) return nullptr;
    if (in.frames <= 0) return nullptr;

    std::vector<float> l = in.channel(0);
    std::vector<float> r = in.channel(1);
    int frames = in.frames;
    // Hydrogen reads one frame past the end in reverse mode (index end_frame): zero here.
    auto at = [&](const std::vector<float>& d, int i) { return (i >= 0 && i < static_cast<int>(d.size())) ? d[i] : 0.0f; };

    if (loopsSet) {
        const char* problem = nullptr;
        if (e.startFrame < 0) problem = "début négatif";
        else if (e.loopFrame < e.startFrame) problem = "début de boucle avant le début";
        else if (e.endFrame < e.loopFrame) problem = "fin avant le début de boucle";
        else if (e.endFrame > frames) problem = "fin après la fin de l'échantillon";
        else if (e.loops < 0) problem = "nombre de boucles négatif";
        else if (static_cast<long long>(e.endFrame - e.loopFrame) * e.loops > 50'000'000LL) problem = "boucles trop longues";
        if (problem != nullptr) {
            if (warning != nullptr) *warning = problem;
        } else {
            const bool fullLoop = e.startFrame == e.loopFrame;
            const int fullLength = e.endFrame - e.startFrame;
            const int loopLength = e.endFrame - e.loopFrame;
            const int newLength = fullLength + loopLength * e.loops;
            std::vector<float> nl(static_cast<size_t>(newLength)), nr(static_cast<size_t>(newLength));
            if (mode == 1 && (e.loops == 0 || fullLoop)) {
                if (fullLoop) {
                    for (int i = 0, j = e.endFrame; i < fullLength; ++i, --j) {
                        nl[i] = at(l, j);
                        nr[i] = at(r, j);
                    }
                } else {
                    const int toLoop = e.loopFrame - e.startFrame;
                    for (int i = 0; i < toLoop; ++i) {
                        nl[i] = l[e.startFrame + i];
                        nr[i] = r[e.startFrame + i];
                    }
                    for (int i = toLoop, j = e.endFrame; i < fullLength; ++i, --j) {
                        nl[i] = at(l, j);
                        nr[i] = at(r, j);
                    }
                }
            } else {
                for (int i = 0; i < fullLength; ++i) {
                    nl[i] = l[e.startFrame + i];
                    nr[i] = r[e.startFrame + i];
                }
            }
            int x = fullLength;
            bool forward = mode == 0;
            const bool pingPong = mode == 2;
            for (int k = 0; k < e.loops; ++k) {
                if (forward) {
                    for (int i = 0; i < loopLength; ++i) {
                        nl[x + i] = l[e.loopFrame + i];
                        nr[x + i] = r[e.loopFrame + i];
                    }
                } else {
                    for (int i = e.endFrame, y = x; i > e.loopFrame; --i, ++y) {
                        nl[y] = at(l, i);
                        nr[y] = at(r, i);
                    }
                }
                x += loopLength;
                if (pingPong) forward = !forward;
            }
            l.swap(nl);
            r.swap(nr);
            frames = newLength;
        }
    }

    // Envelopes: x on a 841-wide scale of the (looped) sample, linear between points.
    auto envelope = [&](const std::vector<std::pair<int, int>>& points, bool isPan) {
        if (points.empty() || frames <= 0) return;
        const float invResolution = static_cast<float>(frames) / 841.0f;
        for (size_t i = 1; i < points.size(); ++i) {
            auto level = [&](int v) {
                const float c = static_cast<float>(std::clamp(v, -1000, 1000));
                return isPan ? (45 - c) / 45.0f : (91 - c) / 91.0f;
            };
            float y = level(points[i - 1].second);
            const float k = level(points[i].second);
            // L'éditeur d'Hydrogen écrit des positions de 0 à 841 : bornées ici (fichier abîmé).
            auto toFrame = [&](int position) { return static_cast<int>(std::clamp(position, 0, 841) * invResolution); };
            int start = toFrame(points[i - 1].first);
            int end = toFrame(points[i].first);
            if (i == points.size() - 1) end = frames;
            const int length = end - start;
            const float step = length != 0 ? (y - k) / length : 0.0f;
            for (int z = start; z < end; ++z) {
                if (z >= 0 && z < frames) {
                    if (!isPan) {
                        l[z] *= y;
                        r[z] *= y;
                    } else if (y < 0) {
                        l[z] *= 1 + y;   // Hydrogen: only one channel is changed
                    } else if (y > 0) {
                        r[z] *= 1 - y;
                    }
                }
                y -= step;
            }
        }
    };
    envelope(e.volume, false);
    envelope(e.pan, true);

    auto out = std::make_shared<Sample>();
    out->left = std::move(l);
    out->right = std::move(r);
    out->frames = frames;
    out->sampleRate = in.sampleRate;
    return out;
}

} // namespace h2
