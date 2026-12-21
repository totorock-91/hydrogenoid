// Hydrogenoid audio engine — platform audio output.
// Copyright (C) 2026 Hydrogenoid contributors. GPL-2.0-or-later.
#pragma once

#include <memory>
#include <string>
#include <vector>

namespace h2 {

class Engine;

struct AudioDeviceInfo {
    int sampleRate = 0;
    int framesPerBurst = 0;    // Android : taille de la rafale matérielle ; PC : période
    int bufferFrames = 0;      // tampon réellement utilisé
    int capacityFrames = 0;    // tampon maximal
    double latencyMs = -1.0;   // latence de sortie estimée, -1 si inconnue
};

class AudioDevice {
public:
    virtual ~AudioDevice() = default;
    virtual bool start() = 0;
    virtual void stop() = 0;
    virtual bool isRunning() const = 0;
    virtual int bufferFrames() const = 0;
    virtual std::string description() const = 0;
    // Buffer underruns ("xruns") since the stream was opened; -1 if unknown.
    virtual int xrunCount() const { return -1; }
    virtual AudioDeviceInfo info() const { return {}; }
    // Output buffer in frames (0 = automatic). Android: applied live; desktop:
    // the output is reopened. Returns false when the value could not be applied.
    virtual bool setBufferFrames(int frames) { (void)frames; return false; }
    // Desktop: playback devices by name, and the one to use ("" = system default).
    virtual std::vector<std::string> outputDevices() { return {}; }
    virtual bool setOutputDevice(const std::string& name) { (void)name; return false; }
};

// Oboe (AAudio/OpenSL ES) on Android, miniaudio (WASAPI, PulseAudio, ALSA,
// JACK, CoreAudio...) on desktops. bufferFrames is a hint (0 = default).
std::unique_ptr<AudioDevice> createAudioDevice(Engine* engine, int bufferFrames);

} // namespace h2
