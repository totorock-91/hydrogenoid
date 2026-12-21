// Hydrogenoid audio engine — Android output through Oboe (AAudio / OpenSL ES).
// Copyright (C) 2026 Hydrogenoid contributors. GPL-2.0-or-later.
#include <android/log.h>
#include <oboe/Oboe.h>

#include <atomic>
#include <chrono>
#include <mutex>
#include <thread>

#include "audio_device.h"
#include "engine.h"
#include "log.h"

namespace h2 {
namespace {

const char* perfModeName(oboe::PerformanceMode mode) {
    switch (mode) {
    case oboe::PerformanceMode::LowLatency: return "faible latence";
    case oboe::PerformanceMode::PowerSaving: return "économie d'énergie";
    default: return "normal";
    }
}

class OboeDevice : public AudioDevice,
                   public oboe::AudioStreamDataCallback,
                   public oboe::AudioStreamErrorCallback {
public:
    OboeDevice(Engine* engine, int bufferFrames) : engine_(engine), requestedBuffer_(bufferFrames) {}

    ~OboeDevice() override { stop(); }

    bool start() override {
        std::lock_guard<std::mutex> lock(mutex_);
        wanted_ = true;
        return openAndStart();
    }

    void stop() override {
        std::thread restart;
        {
            std::lock_guard<std::mutex> lock(mutex_);
            wanted_ = false;
            closeStream();
            restart = std::move(restartThread_);
        }
        if (restart.joinable()) restart.join();
    }

    bool isRunning() const override { return running_.load(); }

    int bufferFrames() const override { return bufferFrames_.load(); }

    AudioDeviceInfo info() const override {
        std::lock_guard<std::mutex> lock(mutex_);
        AudioDeviceInfo i;
        if (stream_ == nullptr) return i;
        i.sampleRate = stream_->getSampleRate();
        i.framesPerBurst = stream_->getFramesPerBurst();
        i.bufferFrames = stream_->getBufferSizeInFrames();
        i.capacityFrames = stream_->getBufferCapacityInFrames();
        auto latency = stream_->calculateLatencyMillis();
        i.latencyMs = latency ? latency.value() : 1000.0 * i.bufferFrames / std::max(1, i.sampleRate);
        return i;
    }

    bool setBufferFrames(int frames) override {
        std::lock_guard<std::mutex> lock(mutex_);
        requestedBuffer_ = std::max(0, frames);
        if (stream_ == nullptr) return true;   // appliqué à l'ouverture
        const int burst = std::max(1, stream_->getFramesPerBurst());
        const int wanted = requestedBuffer_ > 0 ? requestedBuffer_ : burst * 2;
        auto result = stream_->setBufferSizeInFrames(std::max(burst, wanted));
        if (!result) {
            H2_LOGW("audio", "Tampon de %d trames refusé : %s", wanted, oboe::convertToText(result.error()));
            return false;
        }
        bufferFrames_.store(result.value());
        H2_LOGI("audio", "Tampon de sortie : %d trames (%.1f ms)%s", result.value(),
                1000.0 * result.value() / std::max(1, stream_->getSampleRate()), requestedBuffer_ > 0 ? "" : " (automatique)");
        return true;
    }

    int xrunCount() const override {
        std::lock_guard<std::mutex> lock(mutex_);
        if (stream_ == nullptr || !stream_->isXRunCountSupported()) return -1;
        auto count = stream_->getXRunCount();
        // Underruns of the streams closed earlier (reopened after a device change) are kept.
        return count ? previousXruns_ + count.value() : -1;
    }

    std::string description() const override {
        std::lock_guard<std::mutex> lock(mutex_);
        if (stream_ == nullptr) return "Oboe (arrêté)";
        std::string api = stream_->getAudioApi() == oboe::AudioApi::AAudio ? "AAudio" : "OpenSL ES";
        std::string sharing = stream_->getSharingMode() == oboe::SharingMode::Exclusive ? "exclusif" : "partagé";
        return "Oboe " + api + " " + sharing + ", " + std::to_string(stream_->getSampleRate()) + " Hz, tampon " +
               std::to_string(stream_->getBufferSizeInFrames()) + " trames";
    }

    oboe::DataCallbackResult onAudioReady(oboe::AudioStream* stream, void* audioData, int32_t numFrames) override {
        const auto t0 = std::chrono::steady_clock::now();
        engine_->process(static_cast<float*>(audioData), numFrames);
        const auto t1 = std::chrono::steady_clock::now();
        const double used = std::chrono::duration<double>(t1 - t0).count();
        const double available = static_cast<double>(numFrames) / std::max(1, stream->getSampleRate());
        engine_->setCpuLoad(static_cast<float>(used / available));
        return oboe::DataCallbackResult::Continue;
    }

    void onErrorAfterClose(oboe::AudioStream*, oboe::Result error) override {
        running_.store(false);
        H2_LOGW("audio", "Flux audio interrompu (%s) : réouverture sur la sortie par défaut", oboe::convertToText(error));
        // Headphones/USB unplugged: reopen on the new default device.
        std::thread previous;
        {
            std::lock_guard<std::mutex> lock(mutex_);
            if (!wanted_) return;
            previous = std::move(restartThread_);
        }
        if (previous.joinable()) previous.join();
        std::lock_guard<std::mutex> lock(mutex_);
        if (!wanted_) return;
        restartThread_ = std::thread([this] {
            std::this_thread::sleep_for(std::chrono::milliseconds(150));
            std::lock_guard<std::mutex> guard(mutex_);
            if (wanted_) openAndStart();
        });
    }

private:
    bool openAndStart() {
        closeStream();
        oboe::AudioStreamBuilder builder;
        builder.setDirection(oboe::Direction::Output)
            ->setPerformanceMode(oboe::PerformanceMode::LowLatency)
            ->setSharingMode(oboe::SharingMode::Exclusive)
            ->setFormat(oboe::AudioFormat::Float)
            ->setChannelCount(oboe::ChannelCount::Stereo)
            ->setSampleRate(engine_->sampleRate())
            ->setSampleRateConversionQuality(oboe::SampleRateConversionQuality::Medium)
            ->setUsage(oboe::Usage::Media)
            ->setContentType(oboe::ContentType::Music)
            ->setDataCallback(this)
            ->setErrorCallback(this);
        oboe::Result result = builder.openStream(stream_);
        if (result != oboe::Result::OK) {
            H2_LOGW("audio", "Mode exclusif refusé (%s) : essai en mode partagé", oboe::convertToText(result));
            builder.setSharingMode(oboe::SharingMode::Shared);
            result = builder.openStream(stream_);
        }
        if (result != oboe::Result::OK) {
            H2_LOGE("audio", "Ouverture de la sortie audio impossible : %s", oboe::convertToText(result));
            stream_.reset();
            return false;
        }
        const int burst = stream_->getFramesPerBurst();
        const int wantedBuffer = requestedBuffer_ > 0 ? requestedBuffer_ : burst * 2;
        stream_->setBufferSizeInFrames(std::max(burst, wantedBuffer));
        bufferFrames_.store(stream_->getBufferSizeInFrames());
        result = stream_->requestStart();
        if (result != oboe::Result::OK) {
            H2_LOGE("audio", "Démarrage de la sortie audio impossible : %s", oboe::convertToText(result));
            closeStream();
            return false;
        }
        const int rate = std::max(1, stream_->getSampleRate());
        H2_LOGI("audio",
                "Sortie ouverte : Oboe %s, %s, %s, %d Hz (moteur %d Hz), %d canaux, rafale %d trames, "
                "tampon %d trames (%.1f ms) sur %d, périphérique n°%d",
                stream_->getAudioApi() == oboe::AudioApi::AAudio ? "AAudio" : "OpenSL ES",
                stream_->getSharingMode() == oboe::SharingMode::Exclusive ? "exclusif" : "partagé",
                perfModeName(stream_->getPerformanceMode()), stream_->getSampleRate(), engine_->sampleRate(),
                stream_->getChannelCount(), burst, stream_->getBufferSizeInFrames(),
                1000.0 * stream_->getBufferSizeInFrames() / rate, stream_->getBufferCapacityInFrames(),
                stream_->getDeviceId());
        running_.store(true);
        return true;
    }

    void closeStream() {
        if (stream_ != nullptr) {
            if (stream_->isXRunCountSupported()) {
                auto count = stream_->getXRunCount();
                if (count) previousXruns_ += count.value();
            }
            stream_->stop();
            stream_->close();
            stream_.reset();
        }
        running_.store(false);
    }

    Engine* engine_;
    int requestedBuffer_;
    mutable std::mutex mutex_;
    std::shared_ptr<oboe::AudioStream> stream_;
    std::atomic<bool> running_{false};
    std::atomic<int> bufferFrames_{0};
    bool wanted_ = false;
    int previousXruns_ = 0;
    std::thread restartThread_;
};

} // namespace

std::unique_ptr<AudioDevice> createAudioDevice(Engine* engine, int bufferFrames) {
    return std::make_unique<OboeDevice>(engine, bufferFrames);
}

} // namespace h2
