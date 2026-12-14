#pragma once

#include "LinkwitzRileyFilter.h"
#include "WsolaTimeStretcher.h"
#include "BpmPhaseDetector.h"
#include "EchoTailProcessor.h"

#include <cstddef>
#include <cstdint>
#include <vector>
#include <atomic>
#include <mutex>

namespace neonsong::audio {

enum class AutoMixState : int {
    Idle = 0,
    PrebufferingDeckB = 1,
    Analyzing = 2,
    MonitoringOutro = 3,
    FadingAuto = 4,
    FadingFast = 5,
    PostRestore = 6,
    SourceStarved = 7
};

class AutoMixEngine final {
public:
    explicit AutoMixEngine(bool externallyScheduled = false) noexcept;
    ~AutoMixEngine() = default;

    AutoMixEngine(const AutoMixEngine&) = delete;
    AutoMixEngine& operator=(const AutoMixEngine&) = delete;

    void configure(double sampleRate) noexcept;
    void setEnabled(bool enabled) noexcept;
    [[nodiscard]] bool isEnabled() const noexcept;

    void setBarMode(int bars) noexcept; // 8 or 16 bars
    [[nodiscard]] int getBarMode() const noexcept;
    void setCurveType(int curveType) noexcept;
    void setEchoEnabled(bool enabled) noexcept;
    void setAnalyzedBpms(float deckABpm, float deckBBpm) noexcept;
    void setSkipLeadingSilenceTrim(bool skip) noexcept;

    void triggerFadeNow() noexcept; // 4 bars fast blend
    void triggerFadeBars(int bars) noexcept;
    void triggerFadeDurationMs(std::int64_t durationMs) noexcept;
    void reset() noexcept;

    // Writes decoded Float32 stereo PCM for Deck B (incoming track)
    std::size_t writeDeckBPcm(const float* stereoPcm, std::size_t frames) noexcept;

    // Main real-time process callback: mixes Deck A (in/out stereo) and Deck B
    void process(float* deckAStereo, std::size_t frames) noexcept;

    [[nodiscard]] AutoMixState getState() const noexcept;
    [[nodiscard]] float getTransitionProgress() const noexcept;
    [[nodiscard]] std::size_t getDeckBLeadingTrimFrames() const noexcept;
    [[nodiscard]] float getDeckABpm() const noexcept;
    [[nodiscard]] float getDeckBBpm() const noexcept;

private:
    const bool externallyScheduled_;
    double sampleRate_{48000.0};
    std::atomic<bool> enabled_{false};
    std::atomic<int> barMode_{8};
    std::atomic<int> curveType_{0}; // 0 equal-power, 1 smooth S, 2 bass swap, 3 fast drop
    std::atomic<bool> echoEnabled_{true};
    std::atomic<bool> skipLeadingSilenceTrim_{false};
    std::atomic<AutoMixState> state_{AutoMixState::Idle};
    std::atomic<float> deckABpm_{120.0F};
    std::atomic<float> deckBBpm_{120.0F};
    std::atomic<float> analyzedBpmA_{0.0F};
    std::atomic<float> analyzedBpmB_{0.0F};

    LinkwitzRileyFilter deckAFilter_;
    LinkwitzRileyFilter deckBFilter_;
    WsolaTimeStretcher deckBStretcher_;
    BpmPhaseDetector deckADetector_;
    BpmPhaseDetector deckBDetector_;
    EchoTailProcessor deckAEcho_;

    std::vector<float> deckBRingBuffer_;
    std::atomic<std::uint64_t> deckBReadCounter_{0};
    std::atomic<std::uint64_t> deckBWriteCounter_{0};

    std::atomic<std::size_t> deckBLeadingTrimFrames_{0};
    bool deckBTrimCalculated_{false};
    std::size_t deckBTrimmedCount_{0};
    std::size_t deckBMaxTrimFrames_{0};

    // Transition tracking (RT audio thread only)
    std::size_t transitionTotalFrames_{0};
    std::size_t transitionCurrentFrame_{0};
    std::atomic<float> transitionProgress_{0.0F};
    float bassSwapBlend_{0.0F};
    float prevDeckBGain_{0.0F};
    bool deckBStretchActive_{false};
    bool stretchRecoveryStarted_{false};
    std::size_t missingIncomingFrames_{0};

    // Outro energy tracking
    float baselineEnergy_{0.0F};
    float shortTermEnergy_{0.0F};
    std::size_t energyHistoryFrames_{0};

    // Scratch buffers for real-time mixing (allocated in configure() only)
    static constexpr std::size_t kMaxBlockFrames = 512;
    static constexpr std::size_t kMaxScratchInputFrames = kMaxBlockFrames * 2;
    std::vector<float> deckBScratch_;
    std::vector<float> deckBStretchedScratch_;
    std::vector<float> deckAFilterScratch_;
    std::vector<float> deckBFilterScratch_;

    // Lock-free atomic command passing from UI / Binder threads to real-time audio thread
    std::atomic<int> pendingFadeBars_{0};
    std::atomic<std::int64_t> pendingFadeDurationMs_{-1};
    std::atomic_flag dspBusy_ = ATOMIC_FLAG_INIT;

    mutable std::mutex deckBMutex_;

    void acquireDspForControl() noexcept;
    void resetDspState() noexcept;
    void startTransition(AutoMixState mode, int bars, double durationOverrideSeconds = -1.0) noexcept;
    std::size_t readDeckBFrames(float* dstStereo, std::size_t frames) noexcept;
    void mixFadeFrames(float* deckAStereo, std::size_t frames) noexcept;
    void processBlock(float* deckAStereo, std::size_t frames) noexcept;
};

} // namespace neonsong::audio
