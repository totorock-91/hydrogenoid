// Hydrogenoid audio engine — desktop output through miniaudio
// (WASAPI on Windows; PulseAudio/PipeWire, ALSA or JACK on Linux; CoreAudio).
// Backends are loaded at run time: no development package is needed.
// Copyright (C) 2026 Hydrogenoid contributors. GPL-2.0-or-later.
#define MINIAUDIO_IMPLEMENTATION
#define MA_NO_DECODING
#define MA_NO_ENCODING
#define MA_NO_GENERATION
#define MA_NO_RESOURCE_MANAGER
#define MA_NO_NODE_GRAPH
#define MA_NO_ENGINE
#include "../third_party/miniaudio.h"

#include <atomic>
#include <chrono>
#include <mutex>

#include "audio_device.h"
#include "engine.h"
#include "log.h"

namespace h2 {
namespace {

class MiniaudioDevice : public AudioDevice {
public:
    MiniaudioDevice(Engine* engine, int bufferFrames) : engine_(engine), requestedBuffer_(bufferFrames) {}

    ~MiniaudioDevice() override {
        stop();
        std::lock_guard<std::mutex> lock(mutex_);
        if (contextReady_) ma_context_uninit(&context_);
    }

    bool start() override {
        std::lock_guard<std::mutex> lock(mutex_);
        return startLocked();
    }

    void stop() override {
        std::lock_guard<std::mutex> lock(mutex_);
        stopLocked();
    }

    bool isRunning() const override {
        std::lock_guard<std::mutex> lock(mutex_);
        return initialized_ && ma_device_is_started(&device_);
    }

    int bufferFrames() const override {
        std::lock_guard<std::mutex> lock(mutex_);
        return initialized_ ? static_cast<int>(device_.playback.internalPeriodSizeInFrames) : 0;
    }

    std::string description() const override {
        std::lock_guard<std::mutex> lock(mutex_);
        if (!initialized_) return "miniaudio (arrêté)";
        std::string backend = ma_get_backend_name(device_.pContext->backend);
        return backend + " — " + std::string(device_.playback.name) + ", " +
               std::to_string(device_.sampleRate) + " Hz, période " +
               std::to_string(device_.playback.internalPeriodSizeInFrames) + " trames";
    }

    AudioDeviceInfo info() const override {
        std::lock_guard<std::mutex> lock(mutex_);
        AudioDeviceInfo i;
        if (!initialized_) return i;
        i.sampleRate = static_cast<int>(device_.sampleRate);
        i.framesPerBurst = static_cast<int>(device_.playback.internalPeriodSizeInFrames);
        i.bufferFrames = static_cast<int>(device_.playback.internalPeriodSizeInFrames * device_.playback.internalPeriods);
        i.capacityFrames = i.bufferFrames;
        i.latencyMs = 1000.0 * i.bufferFrames / std::max<ma_uint32>(1, device_.sampleRate);
        return i;
    }

    // Sur PC, changer la période demande de rouvrir la sortie (quelques millisecondes de silence).
    bool setBufferFrames(int frames) override {
        std::lock_guard<std::mutex> lock(mutex_);
        requestedBuffer_ = std::max(0, frames);
        if (!initialized_) return true;
        stopLocked();
        return startLocked();
    }

    std::vector<std::string> outputDevices() override {
        std::lock_guard<std::mutex> lock(mutex_);
        std::vector<std::string> names;
        if (!ensureContext()) return names;
        ma_device_info* infos = nullptr;
        ma_uint32 count = 0;
        if (ma_context_get_devices(&context_, &infos, &count, nullptr, nullptr) != MA_SUCCESS) return names;
        for (ma_uint32 k = 0; k < count; ++k) names.emplace_back(infos[k].name);
        return names;
    }

    bool setOutputDevice(const std::string& name) override {
        std::lock_guard<std::mutex> lock(mutex_);
        deviceName_ = name;
        if (!initialized_) return true;
        stopLocked();
        return startLocked();
    }

private:
    bool ensureContext() {
        if (contextReady_) return true;
        if (ma_context_init(nullptr, 0, nullptr, &context_) != MA_SUCCESS) return false;
        contextReady_ = true;
        return true;
    }

    bool startLocked() {
        if (initialized_) return true;
        if (!ensureContext()) {
            H2_LOGE("audio", "Aucun système audio utilisable (miniaudio)");
            return false;
        }
        ma_device_config config = ma_device_config_init(ma_device_type_playback);
        config.playback.format = ma_format_f32;
        config.playback.channels = 2;
        config.sampleRate = static_cast<ma_uint32>(engine_->sampleRate());
        config.periodSizeInFrames = static_cast<ma_uint32>(requestedBuffer_ > 0 ? requestedBuffer_ : 256);
        config.performanceProfile = ma_performance_profile_low_latency;
        config.noPreSilencedOutputBuffer = MA_TRUE;   // the engine writes every frame
        config.dataCallback = &MiniaudioDevice::callback;
        config.notificationCallback = &MiniaudioDevice::notification;
        config.pUserData = this;
        // Périphérique choisi par nom (liste du système), sinon celui par défaut.
        ma_device_id chosen;
        if (!deviceName_.empty()) {
            ma_device_info* infos = nullptr;
            ma_uint32 count = 0;
            bool found = false;
            if (ma_context_get_devices(&context_, &infos, &count, nullptr, nullptr) == MA_SUCCESS) {
                for (ma_uint32 k = 0; k < count; ++k) {
                    if (deviceName_ == infos[k].name) {
                        chosen = infos[k].id;
                        config.playback.pDeviceID = &chosen;
                        found = true;
                        break;
                    }
                }
            }
            if (!found) H2_LOGW("audio", "Sortie « %s » introuvable : sortie par défaut", deviceName_.c_str());
        }
        ma_result result = ma_device_init(&context_, &config, &device_);
        if (result != MA_SUCCESS) {
            H2_LOGE("audio", "Ouverture de la sortie audio impossible : %s (%d)", ma_result_description(result), result);
            return false;
        }
        result = ma_device_start(&device_);
        if (result != MA_SUCCESS) {
            H2_LOGE("audio", "Démarrage de la sortie audio impossible : %s (%d)", ma_result_description(result), result);
            ma_device_uninit(&device_);
            return false;
        }
        initialized_ = true;
        H2_LOGI("audio", "Sortie ouverte : miniaudio %s — %s, %u Hz (interne %u Hz, %s), période %u trames x %u",
                ma_get_backend_name(device_.pContext->backend), device_.playback.name, device_.sampleRate,
                device_.playback.internalSampleRate, ma_get_format_name(device_.playback.internalFormat),
                device_.playback.internalPeriodSizeInFrames, device_.playback.internalPeriods);
        return true;
    }

    void stopLocked() {
        if (!initialized_) return;
        ma_device_uninit(&device_);
        initialized_ = false;
    }

    // Rare events (device unplugged, default output changed): not on the audio thread.
    static void notification(const ma_device_notification* n) {
        switch (n->type) {
        case ma_device_notification_type_rerouted:
            H2_LOGW("audio", "Sortie audio redirigée vers un autre périphérique");
            break;
        case ma_device_notification_type_interruption_began:
            H2_LOGW("audio", "Sortie audio interrompue par le système");
            break;
        case ma_device_notification_type_interruption_ended:
            H2_LOGI("audio", "Fin de l'interruption de la sortie audio");
            break;
        case ma_device_notification_type_stopped:
            H2_LOGI("audio", "Sortie audio arrêtée");
            break;
        default:
            break;
        }
    }

    static void callback(ma_device* device, void* output, const void*, ma_uint32 frames) {
        auto* self = static_cast<MiniaudioDevice*>(device->pUserData);
        const auto t0 = std::chrono::steady_clock::now();
        self->engine_->process(static_cast<float*>(output), static_cast<int>(frames));
        const double used = std::chrono::duration<double>(std::chrono::steady_clock::now() - t0).count();
        const double available = static_cast<double>(frames) / std::max<ma_uint32>(1, device->sampleRate);
        self->engine_->setCpuLoad(static_cast<float>(used / available));
    }

    Engine* engine_;
    int requestedBuffer_;
    std::string deviceName_;
    mutable std::mutex mutex_;
    ma_context context_{};
    bool contextReady_ = false;
    ma_device device_{};
    bool initialized_ = false;
};

} // namespace

std::unique_ptr<AudioDevice> createAudioDevice(Engine* engine, int bufferFrames) {
    return std::make_unique<MiniaudioDevice>(engine, bufferFrames);
}

} // namespace h2
