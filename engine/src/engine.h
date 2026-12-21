// Hydrogenoid audio engine — sampler, sequencer and mixer.
//
// Threading model:
//  - process() runs on the real-time audio thread (or the export thread for
//    offline renders) and never locks or allocates;
//  - every other public method is called from UI/MIDI/loader threads. They
//    talk to the audio thread through lock-free queues and atomic pointer
//    swaps; objects released by the audio thread are freed by collectGarbage().
// Copyright (C) 2026 Hydrogenoid contributors. GPL-2.0-or-later.
#pragma once

#include <atomic>
#include <map>
#include <memory>
#include <mutex>
#include <string>
#include <vector>

#include "common.h"
#include "fx.h"
#include "kit.h"
#include "queues.h"
#include "song.h"
#include "voice.h"

namespace h2 {

struct TransportInfo {
    bool playing = false;
    int mode = 0;                 // PlaybackMode
    double tick = 0.0;            // absolute transport tick
    int column = -1;              // song mode: current column
    double tickInColumn = 0.0;    // song mode: tick inside the column; pattern mode: inside the cycle
    float bpm = 120.0f;
    int cycleLength = kTicksPerBar44;
    bool clockLocked = false;     // following an external MIDI clock
    int countInBeats = 0;         // beats left in the count-in (0 = none)
};

struct MidiConfig {
    int channel = -1;             // -1 = omni, else 0..15
    bool clockSync = false;       // follow the tempo of incoming MIDI clock
    bool transportFollow = false; // obey MIDI Start/Continue/Stop/Song Position
    float syncOffsetMs = 0.0f;    // positive = play later than the clock
};

// Counters for the session log (problems the audio thread cannot report itself).
struct EngineStats {
    int voicesStolen = 0;       // notes cut short because all voices were busy
    int commandsDropped = 0;    // UI commands lost (queue full: audio thread stalled)
    int midiDropped = 0;        // MIDI events lost (queue full)
    int notesDropped = 0;       // sequencer notes lost (note queue full)
    float peakCpuLoad = 0.0f;   // highest audio callback load since the previous read
};

struct RenderOptions {
    std::string path;
    int sampleRate = 48000;
    int bitDepth = 24;
    PlaybackMode mode = PlaybackMode::Song;
    int loops = 1;                // pattern mode: number of cycles; song mode: repetitions
    float tailSeconds = 4.0f;     // maximum time rendered after the end for releases/reverb
    bool includeMetronome = false;
    std::string stemsDir;         // non empty: also write one stereo file per instrument
};

class Engine {
public:
    explicit Engine(int sampleRate);
    ~Engine();

    int sampleRate() const { return sampleRate_; }

    // ---- Real-time thread ------------------------------------------------
    // Renders interleaved stereo float frames.
    void process(float* interleaved, int frames);

    // ---- Kit / song (loader thread) ---------------------------------------
    void commitKit(std::shared_ptr<Kit> kit);
    void commitSong(std::shared_ptr<Song> song);
    SampleCache& sampleCache() { return sampleCache_; }
    void collectGarbage();

    // ---- Transport ----------------------------------------------------------
    // countInBars > 0: that many bars of metronome clicks first (accent on each
    // bar), then the transport starts exactly at the end of the count-in.
    void play(int countInBars = 0);
    void stop(bool rewind = true);
    void locate(long long tick);
    void setMode(PlaybackMode mode);
    void setBpm(float bpm);
    void setLoop(bool loop);
    // Pattern mode: patterns played together. Applied at the end of the
    // current cycle while playing (like Hydrogen), immediately otherwise.
    void setPatternSelection(const std::vector<int>& patterns, bool immediate);
    void setMetronome(bool enabled, float volume);
    // Interpolation of transposed or resampled notes (applies to the notes started next).
    void setInterpolation(Interpolation mode);
    void setGroove(float swing, float humanizeTime, float humanizeVelocity);

    // ---- Mixer --------------------------------------------------------------
    void setMix(int instrument, const MixParams& mix);
    void setCompressor(int instrument, const CompressorParams& params);
    void setReverb(int instrument, const ReverbParams& params);
    void setInstrumentParams(int instrument, const InstrumentParams& params);
    void setMaster(float volume, bool limiter);

    // ---- Live input -----------------------------------------------------------
    void trigger(int instrument, float velocity);
    void midiMessage(int status, int data1, int data2, long long timestampNs);
    void setMidiConfig(const MidiConfig& config);

    // ---- State for the UI -------------------------------------------------------
    TransportInfo transport() const;
    // Fills peaks: per instrument [peakL, peakR, gainReductionDb] then master [L, R].
    // Peaks are reset after reading.
    int readMeters(float* out, int maxInstruments);
    float cpuLoad() const { return cpuLoad_.load(std::memory_order_relaxed); }
    void setCpuLoad(float load) {
        cpuLoad_.store(load, std::memory_order_relaxed);
        atomicMax(peakCpuLoad_, load);
    }
    // Totals since the engine was created; the CPU peak is reset by each call.
    EngineStats stats();

    // ---- Offline render (export) ------------------------------------------------
    // Blocking; renders the committed song with the current mixer settings.
    // Returns 0 on success, a negative error code otherwise.
    int renderToFile(const RenderOptions& options);
    float renderProgress() const { return renderProgress_.load(std::memory_order_relaxed); }
    void cancelRender() { renderCancel_.store(true); }

private:
    enum class CommandType : uint8_t {
        Play, Stop, Locate, SetMode, SetBpm, SetLoop, SetSelection, SetMetronome, SetGroove,
        SetMix, SetCompressor, SetReverb, SetParams, SetMaster, Trigger, SetMidiConfig, SetInterpolation,
    };
    struct Command {
        CommandType type = CommandType::Play;
        int i[16] = {0};
        float f[16] = {0};
        long long l = 0;
    };
    struct MidiEvent {
        uint8_t status = 0, d1 = 0, d2 = 0;
        long long timestampNs = 0;
    };
    struct PendingNote {
        long long frame = 0;         // absolute transport frame
        int instrument = 0;          // >= 0 kit instrument, -1 metronome accent, -2 metronome beat
        float velocity = 0.8f;
        float pan = 0.0f;
        float pitch = 0.0f;
        long long lengthFrames = -1;
        float probability = 1.0f;
        bool noteOff = false;
    };
    struct SelectionChange {
        long long atTick = 0;
        int count = 0;
        int patterns[16] = {0};
        int cycleLength = kTicksPerBar44;
    };

    void push(const Command& c);
    void applyCommand(const Command& c);
    void applySwaps();
    void handleMidi(const MidiEvent& e);
    void handleClock(long long timestampNs);
    void resetMixerFromKit();

    double framesPerTick(float bpm) const;
    float tempoAtTick(double tick) const;
    double framesBetween(double fromTick, double toTick) const;
    void advanceTransport(int frames);
    long long songTick(long long absTick) const;   // wraps for looping
    void scheduleNotes(int frames);
    void queueNotesAtTick(long long absTick);
    void queuePatternNotes(const SongPattern& pattern, int localTick, long long absTick,
                           long long baseFrame, float velocityFactor = 1.0f);
    void insertPending(const PendingNote& n);
    void startDueNotes(int frames);
    void startNote(const PendingNote& n, int offset);
    void startMetronome(bool accent, int offset);
    void releaseInstrument(int instrument);
    Voice* allocateVoice();
    int selectLayer(const Component& comp, int instrument, int componentIndex, float velocity);
    int instrumentForMidiNote(int note) const;
    void processBlock(float* outL, float* outR, int frames);
    void processPlanar(float* outL, float* outR, int frames);
    float baseTempoAt(int column) const;
    double ticksToColumnEnd(double tick) const;   // song mode with timeline
    bool timelineActive() const;
    void stopTransportInternal(bool rewind);
    void startCountIn(int bars);
    void beginPlayback();
    void ensureReverb(int instrument);   // non real-time side

    const int sampleRate_;

    // Owned objects, retained on the non real-time side until the audio thread
    // gives them back through garbage_.
    std::mutex ownersMutex_;
    std::map<const void*, std::shared_ptr<const void>> owners_;
    std::shared_ptr<Kit> lastKit_;
    std::shared_ptr<Song> lastSong_;

    std::atomic<Kit*> pendingKit_{nullptr};
    std::atomic<Song*> pendingSong_{nullptr};
    SpscQueue<const void*, 64> garbage_;
    Kit* kit_ = nullptr;
    Song* song_ = nullptr;
    Kit emptyKit_;
    Song emptySong_;

    MpscQueue<Command, 2048> commands_;
    MpscQueue<MidiEvent, 1024> midi_;
    SampleCache sampleCache_;

    // Mirror of the mixer state on the non real-time side (offline renders).
    std::mutex shadowMutex_;
    struct Shadow {
        std::vector<MixParams> mix;
        std::vector<CompressorParams> comp;
        std::vector<ReverbParams> rev;
        std::vector<InstrumentParams> params;
        float masterVolume = 1.0f;
        bool limiter = true;
        float bpm = 120.0f;
        float swing = 0.0f, humanizeTime = 0.0f, humanizeVelocity = 0.0f;
        bool loop = false;
        PlaybackMode mode = PlaybackMode::Pattern;
        std::vector<int> selection;
        float metronomeVolume = 0.5f;
        Interpolation interpolation = Interpolation::Linear;
    } shadow_;

    // ---- Audio thread state ----
    InstrumentParams params_[kMaxInstruments];
    Interpolation interpolation_ = Interpolation::Linear;
    MixParams mix_[kMaxInstruments];
    CompressorParams compParams_[kMaxInstruments];
    ReverbParams revParams_[kMaxInstruments];
    Compressor comp_[kMaxInstruments];
    // Reverbs are allocated on demand by the non real-time side (they hold
    // ~200 kB of delay lines each) and published once through these atomics.
    std::unique_ptr<Reverb> reverbStore_[kMaxInstruments];
    std::atomic<Reverb*> reverbPtr_[kMaxInstruments];
    int reverbTail_[kMaxInstruments] = {0};
    int roundRobin_[kMaxInstruments][kMaxComponents] = {{0}};
    bool busUsed_[kMaxInstruments] = {false};
    float busL_[kMaxInstruments][kMaxBlock];
    float busR_[kMaxInstruments][kMaxBlock];
    float grDb_[kMaxInstruments] = {0};

    Voice voices_[kMaxVoices];
    long long voiceCounter_ = 0;

    PendingNote noteQueue_[kNoteQueueCapacity];
    int noteQueueSize_ = 0;

    bool playing_ = false;
    long long queueLimit_ = -1;           // offline renders: do not queue ticks >= limit
    PlaybackMode mode_ = PlaybackMode::Pattern;
    bool loop_ = false;
    double tick_ = 0.0;
    long long frame_ = 0;
    long long queueTick_ = 0;
    float bpm_ = 120.0f;
    float swing_ = 0.0f, humanizeTime_ = 0.0f, humanizeVelocity_ = 0.0f;

    // Pattern mode.
    int selection_[16] = {0};
    int selectionCount_ = 0;
    int cycleLength_ = kTicksPerBar44;
    long long cycleStart_ = 0;            // queue side
    bool selectionPending_ = false;
    int pendingSelection_[16] = {0};
    int pendingSelectionCount_ = 0;
    SelectionChange selectionChanges_[8];
    int selectionChangeCount_ = 0;
    long long transportCycleStart_ = 0;   // transport side
    int transportCycleLength_ = kTicksPerBar44;

    // Metronome.
    bool metronomeOn_ = false;
    float metronomeVolume_ = 0.5f;
    std::vector<float> clickAccent_, clickBeat_;
    const std::vector<float>* clickPlaying_ = nullptr;
    int clickPos_ = 0;
    int clickOffset_ = 0;
    bool includeMetronome_ = true;

    float masterVolume_ = 1.0f;
    bool limiter_ = true;
    float masterL_[kMaxBlock];
    float masterR_[kMaxBlock];

    // MIDI.
    MidiConfig midiConfig_;
    long long lastClockNs_ = 0;
    double clockIntervals_[24] = {0};
    int clockIntervalCount_ = 0;
    int clockIntervalPos_ = 0;
    long long clockCount_ = 0;
    bool clockStartPending_ = false;
    bool clockContinuePending_ = false;
    bool clockLocked_ = false;

    // Count-in before playback.
    long long countInFramesLeft_ = 0;
    double countInBeatFrames_ = 1.0;

    Random random_;

    // Shared with the UI.
    std::atomic<bool> uiPlaying_{false};
    std::atomic<int> uiMode_{0};
    std::atomic<double> uiTick_{0.0};
    std::atomic<int> uiColumn_{-1};
    std::atomic<double> uiTickInColumn_{0.0};
    std::atomic<float> uiBpm_{120.0f};
    std::atomic<int> uiCycleLength_{kTicksPerBar44};
    std::atomic<bool> uiClockLocked_{false};
    std::atomic<int> uiCountInBeats_{0};
    AtomicFloat peakL_[kMaxInstruments];
    AtomicFloat peakR_[kMaxInstruments];
    AtomicFloat uiGr_[kMaxInstruments];
    AtomicFloat masterPeakL_{0.0f};
    AtomicFloat masterPeakR_{0.0f};
    std::atomic<float> cpuLoad_{0.0f};
    AtomicFloat peakCpuLoad_{0.0f};
    std::atomic<int> statVoicesStolen_{0};
    std::atomic<int> statCommandsDropped_{0};
    std::atomic<int> statMidiDropped_{0};
    std::atomic<int> statNotesDropped_{0};

    // Offline rendering.
    std::atomic<float> renderProgress_{0.0f};
    std::atomic<bool> renderCancel_{false};
    float* stemOutL_ = nullptr;   // when set, per-instrument post-fader copies (offline only)
    float* stemOutR_ = nullptr;
};

} // namespace h2
