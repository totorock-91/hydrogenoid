// Hydrogenoid audio engine — sampler, sequencer and mixer.
// Timing, humanisation, swing, lead/lag, layer selection, mute groups and
// stop notes reproduce Hydrogen 1.2 (src/core/AudioEngine, Sampler, Note).
// Copyright (C) 2026 Hydrogenoid contributors. GPL-2.0-or-later.
#include "engine.h"

#include <chrono>
#include <thread>

#include "log.h"
#include "wav_writer.h"

namespace h2 {
namespace {

constexpr double kPi = 3.14159265358979323846;

std::vector<float> makeClick(int sampleRate, float frequency, float amplitude) {
    const int frames = sampleRate * 40 / 1000;
    std::vector<float> click(static_cast<size_t>(frames));
    for (int i = 0; i < frames; ++i) {
        const double t = static_cast<double>(i) / sampleRate;
        const double env = std::exp(-t / 0.008);
        click[i] = static_cast<float>(amplitude * env * std::sin(2.0 * kPi * frequency * t));
    }
    return click;
}

long long steadyNowNs() {
    return std::chrono::duration_cast<std::chrono::nanoseconds>(
               std::chrono::steady_clock::now().time_since_epoch())
        .count();
}

// Per-instrument files use FAT "8.3" names because some multitrack recorders
// (TASCAM DP-008EX) only import WAV files named with 8 letters or digits:
// two digits for the instrument number, then up to six letters of its name,
// e.g. "01KICK.WAV".
std::string stemBaseName(int index, const std::string& name) {
    char prefix[16];
    std::snprintf(prefix, sizeof(prefix), "%02d", index + 1);
    std::string out = prefix;
    for (const char c : name) {
        if (out.size() >= 8) break;
        if (c >= 'a' && c <= 'z') out += static_cast<char>(c - 'a' + 'A');
        else if ((c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')) out += c;
    }
    return out;
}

std::string fileNameOf(const std::string& path) {
    const size_t slash = path.find_last_of("/\\");
    return slash == std::string::npos ? path : path.substr(slash + 1);
}

} // namespace

Engine::Engine(int sampleRate) : sampleRate_(sampleRate > 0 ? sampleRate : 48000) {
    kit_ = &emptyKit_;
    song_ = &emptySong_;
    for (int i = 0; i < kMaxInstruments; ++i) {
        comp_[i].prepare(sampleRate_);
        reverbPtr_[i].store(nullptr);
        peakL_[i].store(0.0f);
        peakR_[i].store(0.0f);
        uiGr_[i].store(0.0f);
    }
    std::memset(busL_, 0, sizeof(busL_));
    std::memset(busR_, 0, sizeof(busR_));
    clickAccent_ = makeClick(sampleRate_, 1760.0f, 0.8f);
    clickBeat_ = makeClick(sampleRate_, 1320.0f, 0.55f);
    random_.seed(static_cast<uint64_t>(steadyNowNs()));
}

Engine::~Engine() {
    collectGarbage();
    Kit* k = pendingKit_.exchange(nullptr);
    Song* s = pendingSong_.exchange(nullptr);
    (void)k;
    (void)s;
    // owners_ releases every kit and song; the audio thread must be stopped.
}

// ---------------------------------------------------------------------------
// Non real-time side
// ---------------------------------------------------------------------------

void Engine::push(const Command& c) {
    // If the queue is full the audio thread is not running: the command is
    // dropped and counted (reported in the session log).
    if (!commands_.push(c)) statCommandsDropped_.fetch_add(1, std::memory_order_relaxed);
}

EngineStats Engine::stats() {
    EngineStats s;
    s.voicesStolen = statVoicesStolen_.load(std::memory_order_relaxed);
    s.commandsDropped = statCommandsDropped_.load(std::memory_order_relaxed);
    s.midiDropped = statMidiDropped_.load(std::memory_order_relaxed);
    s.notesDropped = statNotesDropped_.load(std::memory_order_relaxed);
    s.peakCpuLoad = peakCpuLoad_.exchange(0.0f, std::memory_order_relaxed);
    return s;
}

void Engine::ensureReverb(int instrument) {
    if (instrument < 0 || instrument >= kMaxInstruments) return;
    if (reverbStore_[instrument] != nullptr) return;
    auto reverb = std::make_unique<Reverb>();
    reverb->prepare(sampleRate_);
    reverbPtr_[instrument].store(reverb.get(), std::memory_order_release);
    reverbStore_[instrument] = std::move(reverb);
}

void Engine::commitKit(std::shared_ptr<Kit> kit) {
    if (kit == nullptr) return;
    if (static_cast<int>(kit->instruments.size()) > kMaxInstruments) {
        kit->instruments.resize(kMaxInstruments);
    }
    {
        std::lock_guard<std::mutex> lock(shadowMutex_);
        for (size_t i = 0; i < kit->instruments.size(); ++i) {
            if (kit->instruments[i].reverb.enabled) ensureReverb(static_cast<int>(i));
        }
        const size_t n = kit->instruments.size();
        shadow_.mix.resize(n);
        shadow_.comp.resize(n);
        shadow_.rev.resize(n);
        shadow_.params.resize(n);
        for (size_t i = 0; i < n; ++i) {
            shadow_.mix[i] = kit->instruments[i].mix;
            shadow_.comp[i] = kit->instruments[i].compressor;
            shadow_.rev[i] = kit->instruments[i].reverb;
            shadow_.params[i] = kit->instruments[i].params;
        }
    }
    {
        std::lock_guard<std::mutex> lock(ownersMutex_);
        owners_[kit.get()] = kit;
        lastKit_ = kit;
    }
    Kit* replaced = pendingKit_.exchange(kit.get(), std::memory_order_acq_rel);
    if (replaced != nullptr) {
        // Never seen by the audio thread: release it right away.
        std::lock_guard<std::mutex> lock(ownersMutex_);
        if (replaced != lastKit_.get()) owners_.erase(replaced);
    }
    collectGarbage();
}

void Engine::commitSong(std::shared_ptr<Song> song) {
    if (song == nullptr) return;
    song->finalize();
    {
        std::lock_guard<std::mutex> lock(shadowMutex_);
        shadow_.bpm = song->bpm;
        shadow_.swing = song->swing;
        shadow_.humanizeTime = song->humanizeTime;
        shadow_.humanizeVelocity = song->humanizeVelocity;
    }
    {
        std::lock_guard<std::mutex> lock(ownersMutex_);
        owners_[song.get()] = song;
        lastSong_ = song;
    }
    Song* replaced = pendingSong_.exchange(song.get(), std::memory_order_acq_rel);
    if (replaced != nullptr) {
        std::lock_guard<std::mutex> lock(ownersMutex_);
        if (replaced != lastSong_.get()) owners_.erase(replaced);
    }
    collectGarbage();
}

void Engine::collectGarbage() {
    const void* ptr = nullptr;
    std::vector<const void*> released;
    while (garbage_.pop(ptr)) released.push_back(ptr);
    if (!released.empty()) {
        std::lock_guard<std::mutex> lock(ownersMutex_);
        for (const void* p : released) {
            if (p == lastKit_.get() || p == lastSong_.get()) continue;
            owners_.erase(p);
        }
    }
    sampleCache_.purgeUnused();
}

void Engine::play(int countInBars) {
    Command c;
    c.type = CommandType::Play;
    c.i[0] = std::max(0, std::min(countInBars, 8));
    push(c);
}

void Engine::stop(bool rewind) {
    Command c;
    c.type = CommandType::Stop;
    c.i[0] = rewind ? 1 : 0;
    push(c);
}

void Engine::locate(long long tick) {
    Command c;
    c.type = CommandType::Locate;
    c.l = tick;
    push(c);
}

void Engine::setMode(PlaybackMode mode) {
    {
        std::lock_guard<std::mutex> lock(shadowMutex_);
        shadow_.mode = mode;
    }
    Command c;
    c.type = CommandType::SetMode;
    c.i[0] = static_cast<int>(mode);
    push(c);
}

void Engine::setBpm(float bpm) {
    bpm = clampv(bpm, 10.0f, 400.0f);
    {
        std::lock_guard<std::mutex> lock(shadowMutex_);
        shadow_.bpm = bpm;
    }
    Command c;
    c.type = CommandType::SetBpm;
    c.f[0] = bpm;
    push(c);
}

void Engine::setLoop(bool loop) {
    {
        std::lock_guard<std::mutex> lock(shadowMutex_);
        shadow_.loop = loop;
    }
    Command c;
    c.type = CommandType::SetLoop;
    c.i[0] = loop ? 1 : 0;
    push(c);
}

void Engine::setPatternSelection(const std::vector<int>& patterns, bool immediate) {
    {
        std::lock_guard<std::mutex> lock(shadowMutex_);
        shadow_.selection = patterns;
    }
    Command c;
    c.type = CommandType::SetSelection;
    const int count = std::min(static_cast<int>(patterns.size()), 15);
    c.i[0] = count;
    for (int k = 0; k < count; ++k) c.i[k + 1] = patterns[k];
    c.l = immediate ? 1 : 0;
    push(c);
}

void Engine::setMetronome(bool enabled, float volume) {
    {
        std::lock_guard<std::mutex> lock(shadowMutex_);
        shadow_.metronomeVolume = volume;
    }
    Command c;
    c.type = CommandType::SetMetronome;
    c.i[0] = enabled ? 1 : 0;
    c.f[0] = clampv(volume, 0.0f, 1.5f);
    push(c);
}

void Engine::setInterpolation(Interpolation mode) {
    {
        std::lock_guard<std::mutex> lock(shadowMutex_);
        shadow_.interpolation = mode;
    }
    Command c;
    c.type = CommandType::SetInterpolation;
    c.i[0] = static_cast<int>(mode);
    push(c);
}

void Engine::setGroove(float swing, float humanizeTime, float humanizeVelocity) {
    {
        std::lock_guard<std::mutex> lock(shadowMutex_);
        shadow_.swing = swing;
        shadow_.humanizeTime = humanizeTime;
        shadow_.humanizeVelocity = humanizeVelocity;
    }
    Command c;
    c.type = CommandType::SetGroove;
    c.f[0] = clampv(swing, 0.0f, 1.0f);
    c.f[1] = clampv(humanizeTime, 0.0f, 1.0f);
    c.f[2] = clampv(humanizeVelocity, 0.0f, 1.0f);
    push(c);
}

void Engine::setMix(int instrument, const MixParams& mix) {
    if (instrument < 0 || instrument >= kMaxInstruments) return;
    {
        std::lock_guard<std::mutex> lock(shadowMutex_);
        if (instrument < static_cast<int>(shadow_.mix.size())) shadow_.mix[instrument] = mix;
    }
    Command c;
    c.type = CommandType::SetMix;
    c.i[0] = instrument;
    c.i[1] = mix.muted ? 1 : 0;
    c.i[2] = mix.soloed ? 1 : 0;
    c.f[0] = clampv(mix.volume, 0.0f, 2.0f);
    c.f[1] = clampv(mix.pan, -1.0f, 1.0f);
    push(c);
}

void Engine::setCompressor(int instrument, const CompressorParams& p) {
    if (instrument < 0 || instrument >= kMaxInstruments) return;
    {
        std::lock_guard<std::mutex> lock(shadowMutex_);
        if (instrument < static_cast<int>(shadow_.comp.size())) shadow_.comp[instrument] = p;
    }
    Command c;
    c.type = CommandType::SetCompressor;
    c.i[0] = instrument;
    c.i[1] = p.enabled ? 1 : 0;
    c.f[0] = p.thresholdDb;
    c.f[1] = p.ratio;
    c.f[2] = p.attackMs;
    c.f[3] = p.releaseMs;
    c.f[4] = p.kneeDb;
    c.f[5] = p.makeupDb;
    push(c);
}

void Engine::setReverb(int instrument, const ReverbParams& p) {
    if (instrument < 0 || instrument >= kMaxInstruments) return;
    {
        std::lock_guard<std::mutex> lock(shadowMutex_);
        if (p.enabled) ensureReverb(instrument);
        if (instrument < static_cast<int>(shadow_.rev.size())) shadow_.rev[instrument] = p;
    }
    Command c;
    c.type = CommandType::SetReverb;
    c.i[0] = instrument;
    c.i[1] = p.enabled ? 1 : 0;
    c.f[0] = p.roomSize;
    c.f[1] = p.damping;
    c.f[2] = p.wet;
    c.f[3] = p.dry;
    c.f[4] = p.width;
    c.f[5] = p.preDelayMs;
    push(c);
}

void Engine::setInstrumentParams(int instrument, const InstrumentParams& p) {
    if (instrument < 0 || instrument >= kMaxInstruments) return;
    {
        std::lock_guard<std::mutex> lock(shadowMutex_);
        if (instrument < static_cast<int>(shadow_.params.size())) shadow_.params[instrument] = p;
    }
    Command c;
    c.type = CommandType::SetParams;
    c.i[0] = instrument;
    c.i[1] = p.applyVelocity ? 1 : 0;
    c.i[2] = p.filterActive ? 1 : 0;
    c.i[3] = p.muteGroup;
    c.i[4] = p.stopNote ? 1 : 0;
    c.i[5] = static_cast<int>(p.selection);
    c.i[6] = p.midiNote;
    c.f[0] = p.gain;
    c.f[1] = p.pitchOffset;
    c.f[2] = p.randomPitchFactor;
    c.f[3] = p.filterCutoff;
    c.f[4] = p.filterResonance;
    c.f[5] = p.attack;
    c.f[6] = p.decay;
    c.f[7] = p.sustain;
    c.f[8] = p.release;
    push(c);
}

void Engine::setMaster(float volume, bool limiter) {
    {
        std::lock_guard<std::mutex> lock(shadowMutex_);
        shadow_.masterVolume = volume;
        shadow_.limiter = limiter;
    }
    Command c;
    c.type = CommandType::SetMaster;
    c.f[0] = clampv(volume, 0.0f, 2.0f);
    c.i[0] = limiter ? 1 : 0;
    push(c);
}

void Engine::trigger(int instrument, float velocity) {
    Command c;
    c.type = CommandType::Trigger;
    c.i[0] = instrument;
    c.f[0] = clampv(velocity, 0.0f, 1.0f);
    push(c);
}

void Engine::midiMessage(int status, int data1, int data2, long long timestampNs) {
    MidiEvent e;
    e.status = static_cast<uint8_t>(status);
    e.d1 = static_cast<uint8_t>(data1 & 0x7F);
    e.d2 = static_cast<uint8_t>(data2 & 0x7F);
    e.timestampNs = timestampNs;
    if (!midi_.push(e)) statMidiDropped_.fetch_add(1, std::memory_order_relaxed);
}

void Engine::setMidiConfig(const MidiConfig& config) {
    Command c;
    c.type = CommandType::SetMidiConfig;
    c.i[0] = config.channel;
    c.i[1] = config.clockSync ? 1 : 0;
    c.i[2] = config.transportFollow ? 1 : 0;
    c.f[0] = config.syncOffsetMs;
    push(c);
}

TransportInfo Engine::transport() const {
    TransportInfo t;
    t.playing = uiPlaying_.load(std::memory_order_relaxed);
    t.mode = uiMode_.load(std::memory_order_relaxed);
    t.tick = uiTick_.load(std::memory_order_relaxed);
    t.column = uiColumn_.load(std::memory_order_relaxed);
    t.tickInColumn = uiTickInColumn_.load(std::memory_order_relaxed);
    t.bpm = uiBpm_.load(std::memory_order_relaxed);
    t.cycleLength = uiCycleLength_.load(std::memory_order_relaxed);
    t.clockLocked = uiClockLocked_.load(std::memory_order_relaxed);
    t.countInBeats = uiCountInBeats_.load(std::memory_order_relaxed);
    return t;
}

int Engine::readMeters(float* out, int maxInstruments) {
    const int n = std::min(maxInstruments, kMaxInstruments);
    for (int i = 0; i < n; ++i) {
        out[i * 3] = peakL_[i].exchange(0.0f, std::memory_order_relaxed);
        out[i * 3 + 1] = peakR_[i].exchange(0.0f, std::memory_order_relaxed);
        out[i * 3 + 2] = uiGr_[i].load(std::memory_order_relaxed);
    }
    out[n * 3] = masterPeakL_.exchange(0.0f, std::memory_order_relaxed);
    out[n * 3 + 1] = masterPeakR_.exchange(0.0f, std::memory_order_relaxed);
    return n;
}

// ---------------------------------------------------------------------------
// Audio thread
// ---------------------------------------------------------------------------

void Engine::resetMixerFromKit() {
    const int n = static_cast<int>(kit_->instruments.size());
    for (int i = 0; i < kMaxInstruments; ++i) {
        if (i < n) {
            const KitInstrument& ki = kit_->instruments[i];
            params_[i] = ki.params;
            mix_[i] = ki.mix;
            compParams_[i] = ki.compressor;
            revParams_[i] = ki.reverb;
        } else {
            params_[i] = InstrumentParams();
            mix_[i] = MixParams();
            compParams_[i] = CompressorParams();
            revParams_[i] = ReverbParams();
        }
        comp_[i].setParams(compParams_[i]);
        comp_[i].reset();
        if (Reverb* r = reverbPtr_[i].load(std::memory_order_acquire)) {
            r->setParams(revParams_[i]);
            r->reset();
        }
        reverbTail_[i] = 0;
        grDb_[i] = 0.0f;
        for (int c = 0; c < kMaxComponents; ++c) roundRobin_[i][c] = -1;
    }
}

void Engine::applySwaps() {
    if (Kit* k = pendingKit_.exchange(nullptr, std::memory_order_acq_rel)) {
        const Kit* old = kit_;
        kit_ = k;
        for (auto& v : voices_) v.active = false;   // samples of the old kit go away
        noteQueueSize_ = 0;
        clickPlaying_ = nullptr;
        if (playing_) queueTick_ = static_cast<long long>(std::ceil(tick_ - 1e-9));
        resetMixerFromKit();
        if (old != &emptyKit_) garbage_.push(old);
    }
    if (Song* s = pendingSong_.exchange(nullptr, std::memory_order_acq_rel)) {
        const Song* old = song_;
        song_ = s;
        if (!clockLocked_) bpm_ = s->bpm;
        swing_ = s->swing;
        humanizeTime_ = s->humanizeTime;
        humanizeVelocity_ = s->humanizeVelocity;
        // Pattern mode: the cycle follows the (possibly edited) patterns.
        int longest = 0;
        for (int k = 0; k < selectionCount_; ++k) {
            const int p = selection_[k];
            if (p >= 0 && p < static_cast<int>(s->patterns.size())) longest = std::max(longest, s->patterns[p].length);
        }
        cycleLength_ = longest > 0 ? longest : kTicksPerBar44;
        transportCycleLength_ = cycleLength_;
        selectionChangeCount_ = 0;
        if (mode_ == PlaybackMode::Pattern) {
            if (tick_ - transportCycleStart_ >= transportCycleLength_) {
                transportCycleStart_ = static_cast<long long>(std::floor(tick_));
            }
            cycleStart_ = transportCycleStart_;
        } else if (s->lengthTicks > 0 && !loop_ && tick_ >= s->lengthTicks) {
            tick_ = 0.0;
        }
        // Re-queue from the transport position with the new notes.
        noteQueueSize_ = 0;
        if (playing_) queueTick_ = static_cast<long long>(std::ceil(tick_ - 1e-9));
        if (old != &emptySong_) garbage_.push(old);
    }
}

void Engine::beginPlayback() {
    playing_ = true;
    queueTick_ = static_cast<long long>(std::ceil(tick_ - 1e-9));
}

// Clicks on every beat of `bars` bars of what is about to play (the pattern
// cycle, or the song column at the play position), accent on each bar; the
// transport starts when they are over (see processPlanar).
void Engine::startCountIn(int bars) {
    int barTicks = kTicksPerBar44;
    int denominator = 4;
    if (mode_ == PlaybackMode::Song && song_->lengthTicks > 0) {
        const long long st = std::max(0LL, songTick(static_cast<long long>(tick_)));
        const SongColumn& col = song_->columns[song_->columnAtTick(st)];
        barTicks = col.length;
        for (int p : col.patterns) {
            if (p >= 0 && p < static_cast<int>(song_->patterns.size())) {
                denominator = song_->patterns[p].denominator;
                break;
            }
        }
    } else {
        barTicks = cycleLength_;
        for (int k = 0; k < selectionCount_; ++k) {
            const int p = selection_[k];
            if (p >= 0 && p < static_cast<int>(song_->patterns.size())) {
                denominator = song_->patterns[p].denominator;
                break;
            }
        }
    }
    barTicks = std::max(1, barTicks);
    const int beatTicks = std::max(1, kTicksPerBar44 / std::max(1, denominator));   // 48 = noire, 24 = croche
    const int beatsPerBar = std::max(1, (barTicks + beatTicks - 1) / beatTicks);
    const double fpt = framesPerTick(tempoAtTick(tick_));
    countInBeatFrames_ = std::max(1.0, beatTicks * fpt);
    for (int k = 0; k < beatsPerBar * bars; ++k) {
        PendingNote n;
        n.frame = frame_ + static_cast<long long>(std::llround(k * countInBeatFrames_));
        n.instrument = (k % beatsPerBar == 0) ? -1 : -2;
        insertPending(n);
    }
    countInFramesLeft_ = std::max(1LL, static_cast<long long>(std::llround(static_cast<double>(barTicks) * fpt * bars)));
}

void Engine::stopTransportInternal(bool rewind) {
    playing_ = false;
    countInFramesLeft_ = 0;
    noteQueueSize_ = 0;
    clockStartPending_ = false;
    clockContinuePending_ = false;
    if (rewind) {
        tick_ = 0.0;
        queueTick_ = 0;
        cycleStart_ = 0;
        transportCycleStart_ = 0;
        selectionChangeCount_ = 0;
        if (selectionPending_) {
            for (int k = 0; k < pendingSelectionCount_; ++k) selection_[k] = pendingSelection_[k];
            selectionCount_ = pendingSelectionCount_;
            selectionPending_ = false;
        }
        int longest = 0;
        for (int k = 0; k < selectionCount_; ++k) {
            const int p = selection_[k];
            if (p >= 0 && p < static_cast<int>(song_->patterns.size())) longest = std::max(longest, song_->patterns[p].length);
        }
        cycleLength_ = longest > 0 ? longest : kTicksPerBar44;
        transportCycleLength_ = cycleLength_;
    }
}

void Engine::applyCommand(const Command& c) {
    switch (c.type) {
    case CommandType::Play:
        if (!playing_ && countInFramesLeft_ <= 0) {
            if (mode_ == PlaybackMode::Song && song_->lengthTicks <= 0) break;
            noteQueueSize_ = 0;
            if (c.i[0] > 0) {
                startCountIn(c.i[0]);
            } else {
                beginPlayback();
            }
        }
        break;
    case CommandType::Stop:
        stopTransportInternal(c.i[0] != 0);
        break;
    case CommandType::Locate: {
        const long long t = std::max(0LL, c.l);
        noteQueueSize_ = 0;
        if (mode_ == PlaybackMode::Song) {
            tick_ = static_cast<double>(song_->lengthTicks > 0 ? std::min(t, song_->lengthTicks - 1) : 0);
        } else {
            tick_ = static_cast<double>(t % std::max(1, transportCycleLength_));
            cycleStart_ = 0;
            transportCycleStart_ = 0;
            selectionChangeCount_ = 0;
        }
        queueTick_ = static_cast<long long>(std::ceil(tick_ - 1e-9));
        break;
    }
    case CommandType::SetMode: {
        const auto m = static_cast<PlaybackMode>(c.i[0]);
        if (m != mode_) {
            mode_ = m;
            noteQueueSize_ = 0;
            tick_ = 0.0;
            queueTick_ = 0;
            cycleStart_ = 0;
            transportCycleStart_ = 0;
            selectionChangeCount_ = 0;
            if (mode_ == PlaybackMode::Song && song_->lengthTicks <= 0) playing_ = false;
        }
        break;
    }
    case CommandType::SetBpm:
        if (!clockLocked_) bpm_ = c.f[0];
        break;
    case CommandType::SetLoop:
        loop_ = c.i[0] != 0;
        break;
    case CommandType::SetSelection: {
        const int count = clampv(c.i[0], 0, 15);
        if (!playing_ || c.l != 0) {
            for (int k = 0; k < count; ++k) selection_[k] = c.i[k + 1];
            selectionCount_ = count;
            selectionPending_ = false;
            int longest = 0;
            for (int k = 0; k < selectionCount_; ++k) {
                const int p = selection_[k];
                if (p >= 0 && p < static_cast<int>(song_->patterns.size())) longest = std::max(longest, song_->patterns[p].length);
            }
            cycleLength_ = longest > 0 ? longest : kTicksPerBar44;
            transportCycleLength_ = cycleLength_;
            selectionChangeCount_ = 0;
            if (playing_ && mode_ == PlaybackMode::Pattern) {
                // Immediate switch: restart the queue from the transport position.
                noteQueueSize_ = 0;
                if (tick_ - transportCycleStart_ >= transportCycleLength_) transportCycleStart_ = static_cast<long long>(std::floor(tick_));
                cycleStart_ = transportCycleStart_;
                queueTick_ = static_cast<long long>(std::ceil(tick_ - 1e-9));
            }
        } else {
            for (int k = 0; k < count; ++k) pendingSelection_[k] = c.i[k + 1];
            pendingSelectionCount_ = count;
            selectionPending_ = true;
        }
        break;
    }
    case CommandType::SetMetronome:
        metronomeOn_ = c.i[0] != 0;
        metronomeVolume_ = c.f[0];
        break;
    case CommandType::SetInterpolation:
        interpolation_ = static_cast<Interpolation>(std::min(4, std::max(0, c.i[0])));
        break;
    case CommandType::SetGroove:
        swing_ = c.f[0];
        humanizeTime_ = c.f[1];
        humanizeVelocity_ = c.f[2];
        break;
    case CommandType::SetMix: {
        const int i = c.i[0];
        mix_[i].muted = c.i[1] != 0;
        mix_[i].soloed = c.i[2] != 0;
        mix_[i].volume = c.f[0];
        mix_[i].pan = c.f[1];
        break;
    }
    case CommandType::SetCompressor: {
        const int i = c.i[0];
        CompressorParams& p = compParams_[i];
        const bool wasEnabled = p.enabled;
        p.enabled = c.i[1] != 0;
        p.thresholdDb = c.f[0];
        p.ratio = c.f[1];
        p.attackMs = c.f[2];
        p.releaseMs = c.f[3];
        p.kneeDb = c.f[4];
        p.makeupDb = c.f[5];
        comp_[i].setParams(p);
        if (!wasEnabled && p.enabled) comp_[i].reset();
        break;
    }
    case CommandType::SetReverb: {
        const int i = c.i[0];
        ReverbParams& p = revParams_[i];
        const bool wasEnabled = p.enabled;
        p.enabled = c.i[1] != 0;
        p.roomSize = c.f[0];
        p.damping = c.f[1];
        p.wet = c.f[2];
        p.dry = c.f[3];
        p.width = c.f[4];
        p.preDelayMs = c.f[5];
        if (Reverb* r = reverbPtr_[i].load(std::memory_order_acquire)) {
            r->setParams(p);
            if (!wasEnabled && p.enabled) r->reset();
        }
        if (!p.enabled) reverbTail_[i] = 0;
        break;
    }
    case CommandType::SetParams: {
        const int i = c.i[0];
        InstrumentParams& p = params_[i];
        p.applyVelocity = c.i[1] != 0;
        p.filterActive = c.i[2] != 0;
        p.muteGroup = c.i[3];
        p.stopNote = c.i[4] != 0;
        p.selection = static_cast<SampleSelection>(c.i[5]);
        p.midiNote = c.i[6];
        p.gain = c.f[0];
        p.pitchOffset = c.f[1];
        p.randomPitchFactor = c.f[2];
        p.filterCutoff = c.f[3];
        p.filterResonance = c.f[4];
        p.attack = c.f[5];
        p.decay = c.f[6];
        p.sustain = c.f[7];
        p.release = c.f[8];
        break;
    }
    case CommandType::SetMaster:
        masterVolume_ = c.f[0];
        limiter_ = c.i[0] != 0;
        break;
    case CommandType::Trigger: {
        PendingNote n;
        n.instrument = c.i[0];
        n.velocity = c.f[0];
        startNote(n, 0);
        break;
    }
    case CommandType::SetMidiConfig:
        midiConfig_.channel = c.i[0];
        midiConfig_.clockSync = c.i[1] != 0;
        midiConfig_.transportFollow = c.i[2] != 0;
        midiConfig_.syncOffsetMs = c.f[0];
        if (!midiConfig_.clockSync) {
            clockLocked_ = false;
            clockIntervalCount_ = 0;
            lastClockNs_ = 0;
        }
        break;
    }
}

int Engine::instrumentForMidiNote(int note) const {
    const int n = static_cast<int>(kit_->instruments.size());
    for (int i = 0; i < n; ++i) {
        if (params_[i].midiNote == note) return i;
    }
    const int idx = note - 36;   // Hydrogen's default mapping
    return (idx >= 0 && idx < n) ? idx : -1;
}

void Engine::handleClock(long long timestampNs) {
    if (!midiConfig_.clockSync && !midiConfig_.transportFollow) return;
    if (timestampNs <= 0) timestampNs = steadyNowNs();

    if (midiConfig_.clockSync) {
        if (lastClockNs_ > 0) {
            const double interval = static_cast<double>(timestampNs - lastClockNs_);
            if (interval > 0.0 && interval < 2.5e8) {   // slower than 10 BPM means a gap
                clockIntervals_[clockIntervalPos_] = interval;
                clockIntervalPos_ = (clockIntervalPos_ + 1) % 24;
                clockIntervalCount_ = std::min(clockIntervalCount_ + 1, 24);
            } else {
                clockIntervalCount_ = 0;
            }
        }
        lastClockNs_ = timestampNs;
        if (clockIntervalCount_ >= 6) {
            double sum = 0.0;
            for (int k = 0; k < clockIntervalCount_; ++k) sum += clockIntervals_[k];
            const double avg = sum / clockIntervalCount_;
            const double bpm = 60.0e9 / (avg * 24.0);
            if (bpm >= 20.0 && bpm <= 400.0) {
                // Smooth jitter; snap to 0.01 BPM.
                const float target = static_cast<float>(std::round(bpm * 100.0) / 100.0);
                bpm_ = clockLocked_ ? bpm_ + 0.3f * (target - bpm_) : target;
                clockLocked_ = true;
            }
        }
    }

    if (!midiConfig_.transportFollow) return;
    if (clockStartPending_ || clockContinuePending_) {
        if (clockStartPending_) {
            stopTransportInternal(true);
            clockCount_ = 0;
        } else {
            clockCount_ = static_cast<long long>(std::llround(tick_ / 2.0));
        }
        clockStartPending_ = false;
        clockContinuePending_ = false;
        if (!(mode_ == PlaybackMode::Song && song_->lengthTicks <= 0)) {
            playing_ = true;
            noteQueueSize_ = 0;
            queueTick_ = static_cast<long long>(std::ceil(tick_ - 1e-9));
        }
        return;
    }
    if (!playing_) return;
    ++clockCount_;
    // Phase follow: one MIDI clock = 2 Hydrogen ticks.
    const double fpt = framesPerTick(bpm_);
    const double latencyFrames =
        static_cast<double>(steadyNowNs() - timestampNs) * 1e-9 * sampleRate_ -
        midiConfig_.syncOffsetMs * 0.001 * sampleRate_;
    const double expected = clockCount_ * 2.0 + std::max(0.0, latencyFrames) / fpt;
    const double error = expected - tick_;
    if (std::fabs(error) > 6.0) {
        tick_ = std::max(0.0, expected);
        noteQueueSize_ = 0;
        queueTick_ = static_cast<long long>(std::ceil(tick_ - 1e-9));
    } else if (std::fabs(error) > 0.05) {
        tick_ += error * 0.1;
    }
}

void Engine::handleMidi(const MidiEvent& e) {
    const uint8_t status = e.status;
    if (status == 0xF8) {
        handleClock(e.timestampNs);
        return;
    }
    if (status == 0xFA || status == 0xFB) {
        if (midiConfig_.transportFollow) {
            clockStartPending_ = status == 0xFA;
            clockContinuePending_ = status == 0xFB;
        }
        return;
    }
    if (status == 0xFC) {
        if (midiConfig_.transportFollow) stopTransportInternal(false);
        return;
    }
    if (status == 0xF2) {
        if (midiConfig_.transportFollow) {
            const long long beats = static_cast<long long>(e.d1) | (static_cast<long long>(e.d2) << 7);
            const long long t = beats * 12;   // MIDI beat = 16th note = 12 ticks
            noteQueueSize_ = 0;
            tick_ = static_cast<double>(t);
            queueTick_ = t;
            clockCount_ = beats * 6;
        }
        return;
    }
    const int type = status & 0xF0;
    const int channel = status & 0x0F;
    if (midiConfig_.channel >= 0 && channel != midiConfig_.channel) return;
    if (type == 0x90 && e.d2 > 0) {
        const int instrument = instrumentForMidiNote(e.d1);
        if (instrument >= 0) {
            PendingNote n;
            n.instrument = instrument;
            n.velocity = e.d2 / 127.0f;
            startNote(n, 0);
        }
    }
}

double Engine::framesPerTick(float bpm) const {
    return static_cast<double>(sampleRate_) * 60.0 / (static_cast<double>(std::max(bpm, 1.0f)) * kTicksPerQuarter);
}

bool Engine::timelineActive() const {
    return mode_ == PlaybackMode::Song && song_->timelineEnabled && song_->lengthTicks > 0;
}

float Engine::baseTempoAt(int column) const {
    float tempo = bpm_;
    if (!timelineActive() || clockLocked_) return tempo;
    for (int c = 0; c <= column && c < static_cast<int>(song_->columns.size()); ++c) {
        if (song_->columns[c].bpm > 0.0f) tempo = song_->columns[c].bpm;
    }
    return tempo;
}

long long Engine::songTick(long long absTick) const {
    const long long len = song_->lengthTicks;
    if (len <= 0 || absTick < 0) return -1;
    if (loop_) return absTick % len;
    return absTick < len ? absTick : -1;
}

float Engine::tempoAtTick(double tick) const {
    if (!timelineActive()) return bpm_;
    const long long st = songTick(static_cast<long long>(std::floor(tick)));
    if (st < 0) return bpm_;
    return baseTempoAt(song_->columnAtTick(st));
}

double Engine::ticksToColumnEnd(double tick) const {
    const long long whole = static_cast<long long>(std::floor(tick));
    const long long st = songTick(whole);
    if (st < 0) return 1e18;
    const SongColumn& col = song_->columns[song_->columnAtTick(st)];
    const double s = static_cast<double>(st) + (tick - static_cast<double>(whole));
    return static_cast<double>(col.startTick + col.length) - s;
}

double Engine::framesBetween(double fromTick, double toTick) const {
    if (toTick <= fromTick) return (toTick - fromTick) * framesPerTick(tempoAtTick(fromTick));
    if (!timelineActive()) return (toTick - fromTick) * framesPerTick(bpm_);
    double frames = 0.0;
    double t = fromTick;
    for (int guard = 0; t < toTick && guard < 100000; ++guard) {
        const double dist = std::max(ticksToColumnEnd(t), 1e-9);
        const double segEnd = std::min(toTick, t + dist);
        frames += (segEnd - t) * framesPerTick(tempoAtTick(t));
        t = segEnd;
    }
    return frames;
}

void Engine::advanceTransport(int frames) {
    double remaining = static_cast<double>(frames);
    for (int guard = 0; remaining > 1e-9 && guard < 100000; ++guard) {
        const double fpt = framesPerTick(tempoAtTick(tick_));
        if (timelineActive()) {
            const double dist = std::max(ticksToColumnEnd(tick_), 1e-9);
            const double framesToEnd = dist * fpt;
            if (framesToEnd < remaining) {
                tick_ += dist;
                remaining -= framesToEnd;
                continue;
            }
        }
        tick_ += remaining / fpt;
        remaining = 0.0;
    }

    if (mode_ == PlaybackMode::Song) {
        if (!loop_ && tick_ >= static_cast<double>(song_->lengthTicks)) {
            stopTransportInternal(true);
        }
    } else {
        // Pattern mode: follow the cycles queued ahead (selection changes).
        for (int guard = 0; tick_ - transportCycleStart_ >= transportCycleLength_ && guard < 1000; ++guard) {
            transportCycleStart_ += transportCycleLength_;
            if (selectionChangeCount_ > 0 && selectionChanges_[0].atTick <= transportCycleStart_) {
                transportCycleLength_ = selectionChanges_[0].cycleLength;
                for (int k = 1; k < selectionChangeCount_; ++k) selectionChanges_[k - 1] = selectionChanges_[k];
                --selectionChangeCount_;
            }
        }
    }
}

void Engine::insertPending(const PendingNote& n) {
    if (noteQueueSize_ >= kNoteQueueCapacity) {
        statNotesDropped_.fetch_add(1, std::memory_order_relaxed);
        return;
    }
    int pos = noteQueueSize_;
    while (pos > 0 && noteQueue_[pos - 1].frame > n.frame) {
        noteQueue_[pos] = noteQueue_[pos - 1];
        --pos;
    }
    noteQueue_[pos] = n;
    ++noteQueueSize_;
}

void Engine::queuePatternNotes(const SongPattern& pattern, int local, long long absTick, long long baseFrame,
                               float velocityFactor) {
    if (local < 0 || local >= pattern.length) return;
    const int begin = pattern.firstNoteAtTick[local];
    const int end = pattern.firstNoteAtTick[local + 1];
    const int kitSize = static_cast<int>(kit_->instruments.size());
    const double fpt = framesPerTick(tempoAtTick(static_cast<double>(absTick)));
    const double maxLead = kLeadLagTicks * fpt + kMaxTimeHumanizeFrames;
    for (int k = begin; k < end; ++k) {
        const SongNote& sn = pattern.notes[k];
        if (sn.instrument < 0 || sn.instrument >= kitSize) continue;
        double delay = sn.leadLag * kLeadLagTicks * fpt;
        float velocity = sn.velocity;
        if (humanizeVelocity_ != 0.0f) velocity += humanizeVelocity_ * random_.gaussian(kHumanizeVelocitySD);
        if (humanizeTime_ != 0.0f) {
            delay += humanizeTime_ * kMaxTimeHumanizeFrames * random_.gaussian(kHumanizeTimingSD);
        }
        // Swing delays the off-beat 16th notes (Hydrogen: MAX_NOTES / 32 = 6 ticks).
        if (swing_ > 0.0f && (local % 12) == 0 && (local % 24) != 0) delay += 6.0 * fpt * swing_;
        delay = std::max(delay, -maxLead);

        PendingNote n;
        n.frame = std::max(frame_, baseFrame + static_cast<long long>(std::llround(delay)));
        n.instrument = sn.instrument;
        // Hydrogen: humanized velocity clamped, then the song's velocity automation, clamped again.
        n.velocity = clampv(clampv(velocity, 0.0f, 1.0f) * velocityFactor, 0.0f, 1.0f);
        n.pan = sn.pan;
        n.pitch = sn.pitch;
        n.probability = sn.probability;
        n.noteOff = sn.noteOff;
        if (sn.length >= 0) {
            const int len = std::min(sn.length, pattern.length - local);
            n.lengthFrames = static_cast<long long>(len * fpt);
        }
        insertPending(n);
    }
}

void Engine::queueNotesAtTick(long long absTick) {
    const long long baseFrame = frame_ + static_cast<long long>(std::llround(framesBetween(tick_, static_cast<double>(absTick))));
    auto queueClick = [&](bool accent) {
        if (!metronomeOn_) return;
        PendingNote n;
        n.frame = std::max(frame_, baseFrame);
        n.instrument = accent ? -1 : -2;
        insertPending(n);
    };

    if (mode_ == PlaybackMode::Song) {
        const long long st = songTick(absTick);
        if (st < 0) return;
        const int c = song_->columnAtTick(st);
        const SongColumn& col = song_->columns[c];
        const int local = static_cast<int>(st - col.startTick);
        if (local % kTicksPerQuarter == 0) queueClick(local == 0);
        // Velocity automation: column + fraction of the column already played (Hydrogen 1.2).
        const float automation = song_->velocityFactorAt(
            static_cast<float>(c) + static_cast<float>(local) / static_cast<float>(std::max(1, col.length)));
        for (int p : col.patterns) {
            if (p >= 0 && p < static_cast<int>(song_->patterns.size())) {
                queuePatternNotes(song_->patterns[p], local, absTick, baseFrame, automation);
            }
        }
        return;
    }

    long long local = absTick - cycleStart_;
    if (local >= cycleLength_) {
        cycleStart_ += static_cast<long long>(cycleLength_) * (local / cycleLength_);
        if (selectionPending_) {
            for (int k = 0; k < pendingSelectionCount_; ++k) selection_[k] = pendingSelection_[k];
            selectionCount_ = pendingSelectionCount_;
            selectionPending_ = false;
            int longest = 0;
            for (int k = 0; k < selectionCount_; ++k) {
                const int p = selection_[k];
                if (p >= 0 && p < static_cast<int>(song_->patterns.size())) longest = std::max(longest, song_->patterns[p].length);
            }
            cycleLength_ = longest > 0 ? longest : kTicksPerBar44;
            if (selectionChangeCount_ < 8) {
                SelectionChange& ch = selectionChanges_[selectionChangeCount_++];
                ch.atTick = cycleStart_;
                ch.cycleLength = cycleLength_;
                ch.count = selectionCount_;
                for (int k = 0; k < selectionCount_; ++k) ch.patterns[k] = selection_[k];
            }
        }
        local = absTick - cycleStart_;
    }
    if (local % kTicksPerQuarter == 0) queueClick(local == 0);
    for (int k = 0; k < selectionCount_; ++k) {
        const int p = selection_[k];
        if (p >= 0 && p < static_cast<int>(song_->patterns.size())) {
            queuePatternNotes(song_->patterns[p], static_cast<int>(local), absTick, baseFrame);
        }
    }
}

void Engine::scheduleNotes(int frames) {
    if (!playing_) return;
    const double fpt = framesPerTick(tempoAtTick(tick_));
    const double lookahead = kLeadLagTicks * fpt + kMaxTimeHumanizeFrames + 1.0;
    const double target = tick_ + (frames + lookahead) / fpt;
    const long long last = static_cast<long long>(std::floor(target));
    while (queueTick_ <= last) {
        if (queueLimit_ >= 0 && queueTick_ >= queueLimit_) break;
        if (mode_ == PlaybackMode::Song && !loop_ && queueTick_ >= song_->lengthTicks) break;
        queueNotesAtTick(queueTick_);
        ++queueTick_;
    }
}

Voice* Engine::allocateVoice() {
    Voice* oldest = &voices_[0];
    for (auto& v : voices_) {
        if (!v.active) return &v;
        if (v.age < oldest->age) oldest = &v;
    }
    // Voice stealing: the oldest note is cut.
    statVoicesStolen_.fetch_add(1, std::memory_order_relaxed);
    return oldest;
}

int Engine::selectLayer(const Component& comp, int instrument, int componentIndex, float velocity) {
    const int n = static_cast<int>(comp.layers.size());
    if (n == 0) return -1;
    int candidates[kMaxLayers];
    int count = 0;
    const SampleSelection algo = params_[instrument].selection;
    for (int l = 0; l < n && count < kMaxLayers; ++l) {
        const Layer& layer = comp.layers[l];
        if (layer.sample == nullptr) continue;
        if (velocity >= layer.minVelocity && velocity <= layer.maxVelocity) {
            candidates[count++] = l;
            if (algo == SampleSelection::Velocity) break;
        }
    }
    if (count == 0) {
        // Velocity in a hole between layers: nearest layer start (Hydrogen).
        float best = 2.0f;
        int nearest = -1;
        for (int l = 0; l < n; ++l) {
            if (comp.layers[l].sample == nullptr) continue;
            const float d = std::fabs(comp.layers[l].minVelocity - velocity);
            if (d < best) {
                best = d;
                nearest = l;
            }
        }
        if (nearest < 0) return -1;
        candidates[count++] = nearest;
    }
    switch (algo) {
    case SampleSelection::Random:
        return candidates[static_cast<int>(random_.uniform() * count) % count];
    case SampleSelection::RoundRobin: {
        int& rr = roundRobin_[instrument][std::min(componentIndex, kMaxComponents - 1)];
        rr = (rr + 1) % count;
        return candidates[rr];
    }
    case SampleSelection::Velocity:
    default:
        return candidates[0];
    }
}

void Engine::releaseInstrument(int instrument) {
    for (auto& v : voices_) {
        if (v.active && v.instrument == instrument) v.adsr.release();
    }
}

void Engine::startNote(const PendingNote& n, int offset) {
    const int kitSize = static_cast<int>(kit_->instruments.size());
    if (n.instrument < 0 || n.instrument >= kitSize) return;
    const KitInstrument& ki = kit_->instruments[n.instrument];
    const InstrumentParams& ip = params_[n.instrument];

    if (ip.stopNote || n.noteOff) releaseInstrument(n.instrument);
    if (n.noteOff) return;
    if (ip.muteGroup != -1) {
        for (auto& v : voices_) {
            if (v.active && v.instrument != n.instrument && params_[v.instrument].muteGroup == ip.muteGroup) {
                v.adsr.release();
            }
        }
    }

    float pitch = n.pitch + ip.pitchOffset;
    if (ip.randomPitchFactor != 0.0f) pitch += random_.gaussian(kHumanizePitchSD) * ip.randomPitchFactor;

    int sharedLayer = -1;
    const int components = std::min(static_cast<int>(ki.components.size()), kMaxComponents);
    for (int c = 0; c < components; ++c) {
        const Component& comp = ki.components[c];
        int layerIndex;
        if (sharedLayer >= 0 && ip.selection != SampleSelection::Velocity &&
            sharedLayer < static_cast<int>(comp.layers.size()) && comp.layers[sharedLayer].sample != nullptr) {
            layerIndex = sharedLayer;   // Hydrogen reuses the layer across components
        } else {
            layerIndex = selectLayer(comp, n.instrument, c, n.velocity);
        }
        if (layerIndex < 0) continue;
        if (sharedLayer < 0) sharedLayer = layerIndex;
        const Layer& layer = comp.layers[layerIndex];
        if (layer.sample == nullptr || layer.sample->frames <= 0) continue;

        Voice* v = allocateVoice();
        v->active = true;
        v->instrument = n.instrument;
        v->component = c;
        v->age = ++voiceCounter_;
        v->sample = layer.sample.get();
        v->position = 0.0;
        // Hydrogen resamples when the pitch is not 0 or the rates differ (bResample).
        const float totalPitch = pitch + layer.pitch;
        v->step = (totalPitch != 0.0f || layer.sample->sampleRate != sampleRate_)
                      ? hydrogenStep(totalPitch, layer.sample->sampleRate, sampleRate_)
                      : 1.0;
        v->interpolation = interpolation_;
        v->baseGain = (ip.applyVelocity ? n.velocity : 1.0f) * layer.gain * ip.gain * comp.gain;
        v->notePan = n.pan;
        v->startOffset = offset;
        v->lengthFrames = n.lengthFrames;
        v->playedFrames = 0;
        v->adsr.start(ip.attack, ip.decay, ip.sustain, ip.release, static_cast<float>(v->step));
        v->filterActive = ip.filterActive;
        v->cutoff = ip.filterCutoff;
        v->resonance = ip.filterResonance;
        v->lpL = v->lpR = v->bpL = v->bpR = 0.0f;
    }
}

void Engine::startMetronome(bool accent, int offset) {
    clickPlaying_ = accent ? &clickAccent_ : &clickBeat_;
    clickPos_ = 0;
    clickOffset_ = offset;
}

void Engine::startDueNotes(int frames) {
    const long long end = frame_ + frames;
    int k = 0;
    while (k < noteQueueSize_ && noteQueue_[k].frame < end) {
        const PendingNote& n = noteQueue_[k];
        const int offset = static_cast<int>(std::max(0LL, n.frame - frame_));
        if (n.instrument < 0) {
            startMetronome(n.instrument == -1, offset);
        } else if (n.probability >= 1.0f || random_.uniform() <= n.probability) {
            startNote(n, offset);
        }
        ++k;
    }
    if (k > 0) {
        for (int j = k; j < noteQueueSize_; ++j) noteQueue_[j - k] = noteQueue_[j];
        noteQueueSize_ -= k;
    }
}

void Engine::processBlock(float* outL, float* outR, int frames) {
    const int kitSize = static_cast<int>(kit_->instruments.size());
    for (int i = 0; i < kitSize; ++i) busUsed_[i] = false;

    bool anySolo = false;
    for (int i = 0; i < kitSize; ++i) anySolo = anySolo || mix_[i].soloed;

    for (auto& v : voices_) {
        if (!v.active) continue;
        const int i = v.instrument;
        if (i < 0 || i >= kitSize) {
            v.active = false;
            continue;
        }
        float pl, pr;
        panGains(combinedPan(mix_[i].pan, v.notePan), pl, pr);
        v.gainL = v.baseGain * pl;
        v.gainR = v.baseGain * pr;
        if (!busUsed_[i]) {
            std::memset(busL_[i], 0, sizeof(float) * frames);
            std::memset(busR_[i], 0, sizeof(float) * frames);
            busUsed_[i] = true;
        }
        v.render(busL_[i], busR_[i], frames);
    }

    std::memset(masterL_, 0, sizeof(float) * frames);
    std::memset(masterR_, 0, sizeof(float) * frames);

    for (int i = 0; i < kitSize; ++i) {
        Reverb* reverb = revParams_[i].enabled ? reverbPtr_[i].load(std::memory_order_acquire) : nullptr;
        const bool hasSignal = busUsed_[i];
        if (!hasSignal) {
            if (reverb != nullptr && reverbTail_[i] > 0) {
                std::memset(busL_[i], 0, sizeof(float) * frames);
                std::memset(busR_[i], 0, sizeof(float) * frames);
            } else {
                if (stemOutL_ != nullptr) {
                    std::memset(stemOutL_ + static_cast<size_t>(i) * kMaxBlock, 0, sizeof(float) * frames);
                    std::memset(stemOutR_ + static_cast<size_t>(i) * kMaxBlock, 0, sizeof(float) * frames);
                }
                grDb_[i] = 0.0f;
                uiGr_[i].store(0.0f, std::memory_order_relaxed);
                continue;
            }
        }
        float* l = busL_[i];
        float* r = busR_[i];
        grDb_[i] = compParams_[i].enabled ? comp_[i].process(l, r, frames) : 0.0f;
        if (reverb != nullptr) {
            reverb->process(l, r, frames);
            reverbTail_[i] = hasSignal ? reverb->tailFrames() : reverbTail_[i] - frames;
        }
        const bool audible = !mix_[i].muted && (!anySolo || mix_[i].soloed);
        const float volume = audible ? mix_[i].volume : 0.0f;
        float pkL = 0.0f, pkR = 0.0f;
        float* sl = stemOutL_ != nullptr ? stemOutL_ + static_cast<size_t>(i) * kMaxBlock : nullptr;
        float* sr = stemOutR_ != nullptr ? stemOutR_ + static_cast<size_t>(i) * kMaxBlock : nullptr;
        for (int f = 0; f < frames; ++f) {
            const float vl = l[f] * volume;
            const float vr = r[f] * volume;
            masterL_[f] += vl;
            masterR_[f] += vr;
            pkL = std::max(pkL, std::fabs(vl));
            pkR = std::max(pkR, std::fabs(vr));
            if (sl != nullptr) {
                sl[f] = vl * masterVolume_;
                sr[f] = vr * masterVolume_;
            }
        }
        atomicMax(peakL_[i], pkL);
        atomicMax(peakR_[i], pkR);
        uiGr_[i].store(grDb_[i], std::memory_order_relaxed);
    }

    // Metronome click (count-in included), not scaled by the master volume. Mixed
    // before the limiter: added after it, a click on a loud passage went over full
    // scale (1.37 measured) and clipped the analogue output.
    float click[kMaxBlock];
    bool hasClick = false;
    if (clickPlaying_ != nullptr) {
        const std::vector<float>& c = *clickPlaying_;
        const int start = std::min(clickOffset_, frames);
        clickOffset_ = std::max(0, clickOffset_ - frames);
        std::fill(click, click + frames, 0.0f);
        for (int f = start; f < frames && clickPos_ < static_cast<int>(c.size()); ++f) {
            click[f] = c[clickPos_] * metronomeVolume_;
            ++clickPos_;
        }
        hasClick = includeMetronome_;
        if (clickPos_ >= static_cast<int>(c.size())) clickPlaying_ = nullptr;
    }

    float mpL = 0.0f, mpR = 0.0f;
    for (int f = 0; f < frames; ++f) {
        float l = masterL_[f] * masterVolume_;
        float r = masterR_[f] * masterVolume_;
        if (hasClick) {
            l += click[f];
            r += click[f];
        }
        if (limiter_) {
            l = softLimit(l);
            r = softLimit(r);
        }
        outL[f] = l;
        outR[f] = r;
        mpL = std::max(mpL, std::fabs(l));
        mpR = std::max(mpR, std::fabs(r));
    }

    atomicMax(masterPeakL_, mpL);
    atomicMax(masterPeakR_, mpR);
}

void Engine::processPlanar(float* outL, float* outR, int frames) {
    // Real time and export alike: no denormal slowdowns in reverb or filter tails.
    ScopedNoDenormals noDenormals;
    int done = 0;
    while (done < frames) {
        int n = std::min(kMaxBlock, frames - done);
        applySwaps();
        Command c;
        while (commands_.pop(c)) applyCommand(c);
        MidiEvent e;
        while (midi_.pop(e)) handleMidi(e);
        // Décompte : le bloc s'arrête pile à sa fin, le transport démarre au bloc suivant.
        if (countInFramesLeft_ > 0 && countInFramesLeft_ < n) n = static_cast<int>(countInFramesLeft_);

        scheduleNotes(n);
        startDueNotes(n);
        processBlock(outL + done, outR + done, n);
        if (playing_) advanceTransport(n);
        frame_ += n;
        done += n;
        if (countInFramesLeft_ > 0) {
            countInFramesLeft_ -= n;
            if (countInFramesLeft_ <= 0) {
                countInFramesLeft_ = 0;
                beginPlayback();
            }
        }
    }

    uiPlaying_.store(playing_, std::memory_order_relaxed);
    uiCountInBeats_.store(countInFramesLeft_ > 0
                              ? static_cast<int>(std::ceil(static_cast<double>(countInFramesLeft_) / countInBeatFrames_ - 1e-9))
                              : 0,
                          std::memory_order_relaxed);
    uiMode_.store(static_cast<int>(mode_), std::memory_order_relaxed);
    uiTick_.store(tick_, std::memory_order_relaxed);
    uiBpm_.store(tempoAtTick(tick_), std::memory_order_relaxed);
    uiClockLocked_.store(clockLocked_, std::memory_order_relaxed);
    if (mode_ == PlaybackMode::Song) {
        const long long whole = static_cast<long long>(std::floor(tick_));
        const long long st = songTick(whole);
        if (st >= 0) {
            const int c = song_->columnAtTick(st);
            uiColumn_.store(c, std::memory_order_relaxed);
            uiTickInColumn_.store(static_cast<double>(st - song_->columns[c].startTick) + (tick_ - whole),
                                  std::memory_order_relaxed);
            uiCycleLength_.store(song_->columns[c].length, std::memory_order_relaxed);
        } else {
            uiColumn_.store(-1, std::memory_order_relaxed);
            uiTickInColumn_.store(0.0, std::memory_order_relaxed);
        }
    } else {
        uiColumn_.store(-1, std::memory_order_relaxed);
        uiTickInColumn_.store(tick_ - static_cast<double>(transportCycleStart_), std::memory_order_relaxed);
        uiCycleLength_.store(transportCycleLength_, std::memory_order_relaxed);
    }
}

void Engine::process(float* interleaved, int frames) {
    float l[kMaxBlock];
    float r[kMaxBlock];
    int done = 0;
    while (done < frames) {
        const int n = std::min(kMaxBlock, frames - done);
        processPlanar(l, r, n);
        float* out = interleaved + static_cast<size_t>(done) * 2;
        for (int f = 0; f < n; ++f) {
            out[2 * f] = l[f];
            out[2 * f + 1] = r[f];
        }
        done += n;
    }
}

// ---------------------------------------------------------------------------
// Offline render
// ---------------------------------------------------------------------------

int Engine::renderToFile(const RenderOptions& o) {
    renderCancel_.store(false);
    renderProgress_.store(0.0f);
    const auto started = std::chrono::steady_clock::now();
    H2_LOGI("export", "Rendu de %s : %d Hz, %d bits, mode %s, %d passage(s), traîne %.1f s%s%s",
            fileNameOf(o.path).c_str(), o.sampleRate, o.bitDepth, o.mode == PlaybackMode::Song ? "chanson" : "pattern",
            std::max(1, o.loops), o.tailSeconds, o.includeMetronome ? ", métronome" : "",
            o.stemsDir.empty() ? "" : ", pistes séparées");

    std::shared_ptr<Kit> kit;
    std::shared_ptr<Song> song;
    {
        std::lock_guard<std::mutex> lock(ownersMutex_);
        kit = lastKit_;
        song = lastSong_;
    }
    if (kit == nullptr || song == nullptr) {
        H2_LOGE("export", "Rendu impossible : aucun kit ou aucune chanson chargés");
        return -1;
    }
    Shadow sh;
    {
        std::lock_guard<std::mutex> lock(shadowMutex_);
        sh = shadow_;
    }

    auto offline = std::make_unique<Engine>(o.sampleRate);
    offline->includeMetronome_ = o.includeMetronome;
    offline->random_.seed(0xC0FFEEull);

    auto kitCopy = std::make_shared<Kit>(*kit);
    for (size_t i = 0; i < kitCopy->instruments.size(); ++i) {
        KitInstrument& ki = kitCopy->instruments[i];
        if (i < sh.mix.size()) ki.mix = sh.mix[i];
        if (i < sh.comp.size()) ki.compressor = sh.comp[i];
        if (i < sh.rev.size()) ki.reverb = sh.rev[i];
        if (i < sh.params.size()) ki.params = sh.params[i];
    }
    offline->commitKit(kitCopy);
    offline->commitSong(song);
    offline->setMode(o.mode);
    offline->setLoop(o.mode == PlaybackMode::Song && o.loops > 1);
    offline->setPatternSelection(sh.selection, true);
    offline->setMaster(sh.masterVolume, sh.limiter);
    offline->setMetronome(o.includeMetronome, sh.metronomeVolume);
    offline->setInterpolation(sh.interpolation);
    // The song (applied first) carries its own tempo and groove; the live
    // values set by the user take precedence.
    offline->setBpm(sh.bpm);
    offline->setGroove(sh.swing, sh.humanizeTime, sh.humanizeVelocity);
    offline->locate(0);
    offline->play();

    const int loops = std::max(1, o.loops);
    long long endTick;
    if (o.mode == PlaybackMode::Song) {
        if (song->lengthTicks <= 0) {
            H2_LOGE("export", "Rendu impossible : la séquence de la chanson est vide");
            return -3;
        }
        endTick = song->lengthTicks * loops;
    } else {
        int longest = 0;
        for (int p : sh.selection) {
            if (p >= 0 && p < static_cast<int>(song->patterns.size())) longest = std::max(longest, song->patterns[p].length);
        }
        endTick = static_cast<long long>(longest > 0 ? longest : kTicksPerBar44) * loops;
    }
    offline->queueLimit_ = endTick;
    offline->applySwaps();
    {
        Command c;
        while (offline->commands_.pop(c)) offline->applyCommand(c);
    }

    WavWriter master;
    if (!master.open(o.path, o.sampleRate, o.bitDepth)) {
        H2_LOGE("export", "Impossible de créer le fichier %s", o.path.c_str());
        return -4;
    }

    const int kitSize = static_cast<int>(kitCopy->instruments.size());
    std::vector<std::unique_ptr<WavWriter>> stems;
    std::vector<float> stemL, stemR;
    if (!o.stemsDir.empty() && kitSize > 0) {
        stemL.assign(static_cast<size_t>(kitSize) * kMaxBlock, 0.0f);
        stemR.assign(static_cast<size_t>(kitSize) * kMaxBlock, 0.0f);
        offline->stemOutL_ = stemL.data();
        offline->stemOutR_ = stemR.data();
        // PISTES.TXT gives the instrument behind each short file name.
        std::string index = "Pistes séparées : fichier -> instrument\r\n";
        for (int i = 0; i < kitSize; ++i) {
            const std::string file = stemBaseName(i, kitCopy->instruments[i].name) + ".WAV";
            auto w = std::make_unique<WavWriter>();
            if (!w->open(o.stemsDir + "/" + file, o.sampleRate, o.bitDepth)) {
                H2_LOGE("export", "Impossible de créer la piste %s/%s", o.stemsDir.c_str(), file.c_str());
                master.close();
                return -5;
            }
            stems.push_back(std::move(w));
            index += file + "  " + kitCopy->instruments[i].name + "\r\n";
        }
        if (!writeTextFile(o.stemsDir + "/PISTES.TXT", index)) {
            H2_LOGW("export", "Impossible d'écrire %s/PISTES.TXT", o.stemsDir.c_str());
        }
    }

    float outL[kMaxBlock], outR[kMaxBlock];
    const long long tailMax = static_cast<long long>(std::max(0.0f, o.tailSeconds) * o.sampleRate);
    // Frames of music: the transport stops exactly there; what follows is the tail.
    const long long songEnd = std::llround(offline->framesBetween(offline->tick_, static_cast<double>(endTick)));

    // End of the render like Hydrogen 1.2 (DiskWriterDriver), so that exports match
    // Hydrogen's to the frame: the last column is rendered in buffers of 1024 frames
    // counted from its start, each column lasting (int)(float tick size × ticks).
    // Before each buffer past the end of the column, rendering stops when no note
    // sounds any more; from the buffer holding that end on, exactly silent frames
    // are counted (never reset, like Hydrogen) and rendering stops at the 200th.
    // The tail setting stays an upper limit. With a reverb (not in Hydrogen), the
    // previous rule applies: the reverb rings out.
    bool anyReverb = false;
    for (const auto& ki : kitCopy->instruments) anyReverb = anyReverb || ki.reverb.enabled;
    const bool hydrogenEnd = !anyReverb && tailMax > 0;
    long long h2LastStart = 0;
    long long h2LastLength = 0;
    {
        auto columnFrames = [&](int lengthTicks, float bpm) {
            const float tickSize = static_cast<float>(static_cast<double>(o.sampleRate) * 60.0 /
                                                      static_cast<double>(std::max(1.0f, bpm)) / 48.0);
            return static_cast<long long>(tickSize * static_cast<float>(lengthTicks));
        };
        long long total = 0;
        if (o.mode == PlaybackMode::Song) {
            for (int rep = 0; rep < loops; ++rep) {
                for (const auto& col : song->columns) {
                    const long long startTick = col.startTick + static_cast<long long>(rep) * song->lengthTicks;
                    h2LastLength = columnFrames(col.length, offline->tempoAtTick(static_cast<double>(startTick)));
                    total += h2LastLength;
                }
            }
        } else {
            const int cycle = static_cast<int>(endTick / loops);
            for (int rep = 0; rep < loops; ++rep) {
                h2LastLength = columnFrames(cycle, offline->bpm_);
                total += h2LastLength;
            }
        }
        h2LastStart = total - h2LastLength;
    }
    constexpr int kH2Buffer = 1024;
    constexpr int kH2SilentFrames = 200;
    int silentFrames = 0;

    long long written = 0;
    bool transportStopped = false;
    for (;;) {
        if (renderCancel_.load()) {
            master.close();
            H2_LOGW("export", "Rendu annulé");
            return -2;
        }
        long long chunk = kMaxBlock;
        if (written < songEnd) chunk = std::min(chunk, songEnd - written);
        if (hydrogenEnd) {
            const long long rel = written - h2LastStart;
            chunk = std::min(chunk, rel >= 0 ? kH2Buffer - rel % kH2Buffer : -rel);
        }
        if (written >= songEnd) {
            if (!transportStopped) {
                offline->stopTransportInternal(false);
                transportStopped = true;
            }
            if (tailMax == 0 || written - songEnd >= tailMax) break;
            bool sounding = false;
            for (const auto& v : offline->voices_) sounding = sounding || v.active;
            if (hydrogenEnd) {
                const long long rel = written - h2LastStart;
                if (rel >= h2LastLength && rel % kH2Buffer == 0 && !sounding) break;
            } else {
                bool ringing = sounding;
                for (int i = 0; i < kitSize; ++i) ringing = ringing || (offline->revParams_[i].enabled && offline->reverbTail_[i] > 0);
                if (!ringing) break;
            }
            chunk = std::min(chunk, songEnd + tailMax - written);
        } else {
            renderProgress_.store(static_cast<float>(written) / static_cast<float>(std::max(1LL, songEnd)) * 0.97f);
        }
        const int n = static_cast<int>(std::max(1LL, chunk));
        offline->processPlanar(outL, outR, n);
        int frames = n;
        bool silenceReached = false;
        if (hydrogenEnd) {
            const long long rel = written - h2LastStart;
            if (rel >= 0 && h2LastLength - (rel - rel % kH2Buffer) < kH2Buffer) {
                for (int i = 0; i < n; ++i) {
                    if (outL[i] == 0.0f && outR[i] == 0.0f) ++silentFrames;
                    if (silentFrames == kH2SilentFrames) {
                        frames = i + 1;
                        silenceReached = true;
                        break;
                    }
                }
            }
        }
        master.write(outL, outR, frames);
        for (int i = 0; i < static_cast<int>(stems.size()); ++i) {
            stems[i]->write(stemL.data() + static_cast<size_t>(i) * kMaxBlock,
                            stemR.data() + static_cast<size_t>(i) * kMaxBlock, frames);
        }
        written += frames;
        if (silenceReached) break;
    }
    bool ok = master.close();
    for (auto& w : stems) ok = w->close() && ok;
    renderProgress_.store(1.0f);
    const double elapsed = std::chrono::duration<double>(std::chrono::steady_clock::now() - started).count();
    if (ok) {
        H2_LOGI("export", "Rendu terminé : %lld trames (%.2f s de musique) en %.2f s", master.framesWritten(),
                static_cast<double>(master.framesWritten()) / o.sampleRate, elapsed);
    } else {
        H2_LOGE("export", "Erreur d'écriture du fichier %s (disque plein ?)", o.path.c_str());
    }
    return ok ? 0 : -6;
}

} // namespace h2
