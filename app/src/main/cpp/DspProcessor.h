#pragma once

#include <algorithm>
#include <array>
#include <atomic>
#include <cmath>
#include <cstddef>
#include <cstdint>

#include "ParametricEq.h"

namespace neonsong::audio {

class DspProcessor final {
public:
    static constexpr std::size_t kEqualizerBandCount = 16;
    static constexpr std::size_t kMaxChannels = 12; // 7.1.4 Dolby Atmos (FL,FR,FC,LFE,BL,BR,SL,SR,TFL,TFR,TBL,TBR)

    // Anthropometric 3D HRTF Head Radius Scale bounds & presets:
    // 0.88 = Small (~7.7 cm), 1.00 = KEMAR Standard (8.75 cm), 1.12 = Wide (~9.8 cm)
    static constexpr float kHrtfHeadScaleMin = 0.85F;
    static constexpr float kHrtfHeadScaleDefault = 1.00F;
    static constexpr float kHrtfHeadScaleMax = 1.18F;
    static constexpr float kHrtfHeadPresetSmall = 0.88F;
    static constexpr float kHrtfHeadPresetStandard = 1.00F;
    static constexpr float kHrtfHeadPresetWide = 1.12F;

    // 3D Vocal vs. Instrument Separation bounds & presets:
    // 0.40 = Natural Blend, 0.75 = Studio 3D Split (Default), 1.00 = Holographic Isolation
    static constexpr float kVocalSeparationMin = 0.00F;
    static constexpr float kVocalSeparationDefault = 0.75F;
    static constexpr float kVocalSeparationMax = 1.00F;
    static constexpr float kVocalSeparationPresetNatural = 0.40F;
    static constexpr float kVocalSeparationPresetStudio = 0.75F;
    static constexpr float kVocalSeparationPresetHolographic = 1.00F;

    DspProcessor() noexcept;
    ~DspProcessor();

    DspProcessor(const DspProcessor&) = delete;
    DspProcessor& operator=(const DspProcessor&) = delete;
    DspProcessor(DspProcessor&&) = delete;
    DspProcessor& operator=(DspProcessor&&) = delete;

    void configure(double sampleRate) noexcept;
    void reset() noexcept;
    void setStudioMasterClarity(bool enabled) noexcept;
    void setBitPerfect(bool enabled) noexcept;
    void setPeakProtectionEnabled(bool enabled) noexcept;
    void setBauerCrossfeedEnabled(bool enabled) noexcept;
    void setAnalogTubeWarmthEnabled(bool enabled) noexcept;
    void setMonoBassEnabled(bool enabled) noexcept;
    void setSpatialImmersionEnabled(bool enabled) noexcept;
    void setSpatialImmersionStrength(float strength) noexcept;
    void setSpatialTone(float bass, float treble) noexcept;
    void setHrtfHeadScale(float scale) noexcept;
    void setVocalInstrumentSeparation(float separation) noexcept;
    static void broadcastSpatialImmersionEnabled(bool enabled);
    static void broadcastSpatialImmersionStrength(float strength);
    static void broadcastHrtfHeadScale(float scale);
    static void broadcastVocalInstrumentSeparation(float separation);

    [[nodiscard]] bool isSpatialImmersionEnabled() const noexcept {
        return targetSpatialImmersionEnabled_.load(std::memory_order_acquire);
    }

    [[nodiscard]] float getHrtfHeadScale() const noexcept {
        return targetHrtfHeadScale_.load(std::memory_order_acquire);
    }

    [[nodiscard]] float getVocalInstrumentSeparation() const noexcept {
        return targetVocalInstrumentSeparation_.load(std::memory_order_acquire);
    }

    void setEqualizer(
        bool enabled,
        const float* gainsDb,
        std::size_t gainCount) noexcept;
    static constexpr std::size_t kClarityTrimCount = 8;
    static constexpr int kClarityPresetReference = 0;
    static constexpr int kClarityPresetSpeaker = 1;
    static constexpr int kClarityPresetHeadphone = 2;
    static constexpr int kClarityPresetDac = 3;
    void setClarityWet(float wet) noexcept;
    void setClarityTrims(const float* trimsDb, std::size_t trimCount) noexcept;
    void setClarityPreset(int preset) noexcept;
    void setClarityAtmosBypass(bool bypass) noexcept;
    static void broadcastClarityWet(float wet);
    static void broadcastClarityTrims(const float* trimsDb, std::size_t trimCount);
    static void broadcastClarityPreset(int preset);
    static void broadcastClarityAtmosBypass(bool bypass);
    void process(
        float* interleaved,
        std::int32_t frameCount,
        std::int32_t channelCount = 2) noexcept;

    [[nodiscard]] bool isStudioMasterClarityEnabled() const noexcept {
        return targetEnabled_.load(std::memory_order_acquire);
    }

    [[nodiscard]] bool isBitPerfectEnabled() const noexcept {
        return bitPerfectEnabled_.load(std::memory_order_acquire);
    }

    void consumeHapticTelemetry(float& outBassPeak, float& outTransientPeak) noexcept;

private:
    struct Biquad final {
        double b0{1.0};
        double b1{0.0};
        double b2{0.0};
        double a1{0.0};
        double a2{0.0};
        std::array<double, kMaxChannels> z1{};
        std::array<double, kMaxChannels> z2{};

        static Biquad highPass(double sampleRate, double frequency, double q) noexcept;
        static Biquad peaking(
            double sampleRate,
            double frequency,
            double q,
            double gainDb) noexcept;
        static Biquad highShelf(
            double sampleRate,
            double frequency,
            double slope,
            double gainDb) noexcept;
        void setPeaking(
            double sampleRate,
            double frequency,
            double q,
            double gainDb) noexcept;
        void setHighShelf(
            double sampleRate,
            double frequency,
            double slope,
            double gainDb) noexcept;

        [[nodiscard]] inline float tick(float input, std::size_t channel) noexcept {
            const double value = static_cast<double>(input);
            const double output = b0 * value + z1[channel];
            z1[channel] = b1 * value - a1 * output + z2[channel];
            z2[channel] = b2 * value - a2 * output;
            return static_cast<float>(output);
        }

        inline void sanitizeState(std::size_t activeChannels) noexcept {
            for (std::size_t ch = 0; ch < activeChannels; ++ch) {
                if (!std::isfinite(z1[ch]) || !std::isfinite(z2[ch])) {
                    z1[ch] = 0.0;
                    z2[ch] = 0.0;
                } else {
                    if (std::abs(z1[ch]) < 1.0e-20) z1[ch] = 0.0;
                    if (std::abs(z2[ch]) < 1.0e-20) z2[ch] = 0.0;
                }
            }
        }

        [[nodiscard]] inline double magnitudeSquared(double cos1, double cos2, double sin1Sq) const noexcept {
            const double numRe = b0 + b1 * cos1 + b2 * cos2;
            const double denRe = 1.0 + a1 * cos1 + a2 * cos2;
            const double numIm = b1 + 2.0 * b2 * cos1;
            const double denIm = a1 + 2.0 * a2 * cos1;
            return (numRe * numRe + sin1Sq * numIm * numIm) /
                   std::max(denRe * denRe + sin1Sq * denIm * denIm, 1.0e-24);
        }

        inline void clear() noexcept {
            z1.fill(0.0);
            z2.fill(0.0);
        }
    };

    struct Crossfeed final {
        double a0Low{0.0};
        double b1Low{0.0};
        double a0High{1.0};
        double a1High{0.0};
        double b1High{0.0};
        double gain{1.0};
        std::array<double, 2> low{};
        std::array<double, 2> high{};
        std::array<double, 2> previousInput{};

        void configure(double sampleRate, double cutoffHz, double levelDb) noexcept;

        inline void process(float& left, float& right) noexcept {
            const double inputLeft = static_cast<double>(left);
            const double inputRight = static_cast<double>(right);
            low[0] = a0Low * inputLeft + b1Low * low[0];
            low[1] = a0Low * inputRight + b1Low * low[1];
            high[0] = a0High * inputLeft + a1High * previousInput[0] + b1High * high[0];
            high[1] = a0High * inputRight + a1High * previousInput[1] + b1High * high[1];
            previousInput[0] = inputLeft;
            previousInput[1] = inputRight;

            if (std::abs(low[0]) < 1.0e-20) low[0] = 0.0;
            if (std::abs(low[1]) < 1.0e-20) low[1] = 0.0;
            if (std::abs(high[0]) < 1.0e-20) high[0] = 0.0;
            if (std::abs(high[1]) < 1.0e-20) high[1] = 0.0;

            left = static_cast<float>((high[0] + low[1]) * gain);
            right = static_cast<float>((high[1] + low[0]) * gain);
        }

        inline void sanitizeState() noexcept {
            auto scrub = [](double& v) noexcept {
                if (!std::isfinite(v) || std::abs(v) < 1.0e-20) v = 0.0;
            };
            scrub(low[0]);
            scrub(low[1]);
            scrub(high[0]);
            scrub(high[1]);
            scrub(previousInput[0]);
            scrub(previousInput[1]);
        }

        inline void clear() noexcept {
            low.fill(0.0);
            high.fill(0.0);
            previousInput.fill(0.0);
        }
    };

    double sampleRate_{48000.0};
    float currentWet_{0.0F};
    float currentCrossfeedWet_{0.0F};
    float currentTubeWarmthWet_{0.0F};
    float currentMonoBassWet_{0.0F};
    float rampPerFrame_{1.0F / 2400.0F};
    std::atomic<bool> targetEnabled_{false};
    std::atomic<bool> bitPerfectEnabled_{false};
    std::atomic<bool> peakProtectionEnabled_{false};
    std::atomic<bool> targetEqualizerEnabled_{false};
    std::atomic<bool> targetBauerCrossfeedEnabled_{false};
    std::atomic<bool> targetAnalogTubeWarmthEnabled_{false};
    std::atomic<bool> targetMonoBassEnabled_{false};
    std::atomic<std::uint32_t> targetEqualizerRevision_{0};
    std::array<std::atomic<float>, kEqualizerBandCount> targetEqGainsDb_{};
    std::array<float, kEqualizerBandCount> currentEqGainsDb_{};
    std::array<Biquad, kEqualizerBandCount> equalizerBands_{};
    std::int32_t equalizerUpdateCountdown_{0};
    std::int32_t equalizerHeadroomCountdown_{0};
    bool equalizerHeadroomDirty_{false};
    struct EqTestPoint {
        double frequency{0.0};
        double cos1{0.0};
        double cos2{0.0};
        double sin1Sq{0.0};
        float spectralWeight{1.0F};
    };
    static constexpr std::size_t kEqTotalPoints = (kEqualizerBandCount - 1U) * 4U + 1U;
    std::array<EqTestPoint, kEqTotalPoints> eqTestPoints_{};
    std::size_t activeEqTestPointCount_{0};
    std::uint32_t appliedEqualizerRevision_{0};
    std::uint32_t activeEqualizerBands_{0};
    float currentPreampDb_{0.0F};
    float currentPreampGain_{1.0F};
    float equalizerMaximumBoostDb_{0.0F};
    float limiterGain_{1.0F};
    float equalizerGainSmoothing_{0.1F};
    float limiterRelease_{0.001F};
    float dcBlockerR_{0.999F};
    std::array<double, kMaxChannels> dcXPrev_{};
    std::array<double, kMaxChannels> dcYPrev_{};
    float tubeDcBlockerR_{0.999F};
    std::array<double, kMaxChannels> tubeDcXPrev_{};
    std::array<double, kMaxChannels> tubeDcYPrev_{};
    std::int32_t microFadeFrameCount_{96};
    std::int32_t microFadePosition_{0};
    bool clarityChainActive_{false};
    bool crossfeedChainActive_{false};
    bool tubeChainActive_{false};
    bool monoBassChainActive_{false};
    bool spatialChainActive_{false};

    float transientFastAttack_{0.016F};
    float transientSlowAttack_{0.0008F};
    float transientRelease_{0.0003F};
    float transientFastRelease_{0.00165F};
    float transientFastEnv_{0.0F};
    float transientSlowEnv_{0.0F};
    float tubeLowPassAlpha_{0.028F};
    float hapticSubAlpha_{0.012F};
    std::array<float, kMaxChannels> tubeLowPassState_{};
    std::array<float, kMaxChannels> claritySubState_{};
    std::atomic<float> hapticBassPeak_{0.0F};
    std::atomic<float> hapticTransientPeak_{0.0F};
    float hapticSubState_{0.0F};

    std::atomic<float> targetClarityWet_{1.0F};
    float currentClarityWet_{1.0F};
    std::atomic<std::uint32_t> targetClarityTrimRevision_{0};
    std::uint32_t appliedClarityTrimRevision_{0};
    std::array<std::atomic<float>, kClarityTrimCount> targetClarityTrimsDb_{};
    std::array<float, kClarityTrimCount> currentClarityTrimsDb_{};
    std::array<float, kClarityTrimCount> appliedClarityTrimsDb_{};
    std::array<float, kClarityTrimCount> clarityTrimLinear_{
        1.0F, 1.0F, 1.0F, 1.0F, 1.0F, 1.0F, 1.0F, 1.0F};
    float clarityExciterAmount_{0.18F};
    std::atomic<bool> atmosBypassEnabled_{false};
    Biquad subBassHighPass_{};
    Biquad bassFoundation_{};
    Biquad lowMidSeparation_{};
    Biquad boxinessControl_{};
    Biquad presenceDetail_{};
    Biquad airDetail_{};
    Biquad monoBassFilter_{};
    Biquad airExciterFilter_{};
    Crossfeed crossfeed_{};

    struct SpatialImmersionStage final {
        static constexpr std::size_t kMaxDelaySamples = 8192U;
        static constexpr std::size_t kDelayMask = kMaxDelaySamples - 1U;
        static constexpr std::size_t kItdBufferSize = 512U;
        static constexpr std::size_t kItdMask = kItdBufferSize - 1U;

        float bassAlpha{0.023F};
        float vocalLowAlpha{0.041F};
        float vocalHighAlpha{0.310F};
        float hfDampAlpha{0.42F};
        float headShadowAlpha{0.22F};
        float rearShadowAlpha{0.46F};
        float pinnaG{0.72F};
        float pinnaA1{0.5F};
        float pinnaA2{0.36F};
        float pinnaA3{0.26F};
        float pinnaK{1.0F / 2.2F};
        float vocalEnvAlpha{0.004F};

        float hrtfHeadScale{kHrtfHeadScaleDefault};

        struct ItdTap {
            std::size_t frames{};
            float fraction{};
        };
        std::array<ItdTap, 4> earDelays{};
        std::size_t itdWriteIdx{0U};

        std::array<std::array<float, kItdBufferSize>, 4> itdDelayL{};
        std::array<std::array<float, kItdBufferSize>, 4> itdDelayR{};
        std::array<float, 4> contraShadowL{};
        std::array<float, 4> contraShadowR{};
        std::array<float, 4> rearShadowL{};
        std::array<float, 4> rearShadowR{};
        std::array<float, 4> pinnaIc1EqL{};
        std::array<float, 4> pinnaIc2EqL{};
        std::array<float, 4> pinnaIc1EqR{};
        std::array<float, 4> pinnaIc2EqR{};
        float lowSideState{};
        float vocalLowState{};
        float vocalHighState{};
        float midVocalEnv{};
        float dampState{};
        std::array<float, 4> surroundPairStates{};

        // Store only the stereo difference. Every tap then has identical timing
        // and magnitude in both ears, and a mono source cannot excite the room.
        struct ReflectionTaps {
            std::size_t late, rear, height, side;
        };
        std::array<ReflectionTaps, 3> rooms{};
        std::size_t writeIdx{0U};
        std::array<float, kMaxDelaySamples> roomDelay{};

        inline void updateHeadScale(double sampleRate, float headSizeScale) noexcept {
            const double sr = std::max(sampleRate, 8000.0);
            constexpr double kTwoPi = 6.2831853071795864769;
            hrtfHeadScale = std::clamp(headSizeScale, kHrtfHeadScaleMin, kHrtfHeadScaleMax);
            const double scale = static_cast<double>(hrtfHeadScale);

            headShadowAlpha = static_cast<float>(1.0 - std::exp(-kTwoPi * (1750.0 / scale) / sr));
            rearShadowAlpha = static_cast<float>(1.0 - std::exp(-kTwoPi * (4400.0 / scale) / sr));

            const double notchHz = std::min((7200.0 / scale), sr * 0.42);
            pinnaG = static_cast<float>(std::tan(3.14159265358979323846 * notchHz / sr));
            pinnaK = 1.0F / 2.2F;
            pinnaA1 = 1.0F / (1.0F + pinnaG * (pinnaG + pinnaK));
            pinnaA2 = pinnaG * pinnaA1;
            pinnaA3 = pinnaG * pinnaA2;

            const float maxItd = static_cast<float>(kItdMask - 2U);
            const auto tap = [&](double delaySeconds) -> ItdTap {
                const float samples = std::clamp(static_cast<float>(sr * delaySeconds * scale), 1.0F, maxItd);
                const auto whole = static_cast<std::size_t>(samples);
                return {whole, samples - static_cast<float>(whole)};
            };
            earDelays = {tap(0.0003807), tap(0.0006557), tap(0.0002692), tap(0.0002692)};
        }

        void configure(double sampleRate, float headSizeScale = kHrtfHeadScaleDefault) noexcept {
            const double sr = std::max(sampleRate, 8000.0);
            constexpr double kTwoPi = 6.2831853071795864769;

            bassAlpha = static_cast<float>(1.0 - std::exp(-kTwoPi * 180.0 / sr));
            vocalLowAlpha = static_cast<float>(1.0 - std::exp(-kTwoPi * 310.0 / sr));
            vocalHighAlpha = static_cast<float>(1.0 - std::exp(-kTwoPi * 3500.0 / sr));
            hfDampAlpha = static_cast<float>(1.0 - std::exp(-kTwoPi * 4200.0 / sr));
            vocalEnvAlpha = static_cast<float>(1.0 - std::exp(-1.0 / (sr * 0.012)));

            // Fixed early reflections for Nearfield, Hall and Dome. Morph their outputs
            // when the room changes so a moving delay head cannot pitch-bend the music.
            constexpr double roomSizes[] = {0.55, 1.0, 1.55};
            for (std::size_t i = 0; i < rooms.size(); ++i) {
                const auto tap = [&](double ms) {
                    const auto frames = static_cast<std::size_t>(std::llround(sr * roomSizes[i] * ms / 1000.0));
                    return std::clamp<std::size_t>(frames, 1U, kDelayMask);
                };
                rooms[i] = {tap(16.0), tap(9.9), tap(5.85), tap(3.3)};
            }

            updateHeadScale(sr, headSizeScale);
            clear();
        }

        inline void clear() noexcept {
            lowSideState = vocalLowState = vocalHighState = midVocalEnv = dampState = 0.0F;
            surroundPairStates.fill(0.0F);
            contraShadowL.fill(0.0F);
            contraShadowR.fill(0.0F);
            rearShadowL.fill(0.0F);
            rearShadowR.fill(0.0F);
            pinnaIc1EqL.fill(0.0F);
            pinnaIc2EqL.fill(0.0F);
            pinnaIc1EqR.fill(0.0F);
            pinnaIc2EqR.fill(0.0F);
            for (auto& buf : itdDelayL) buf.fill(0.0F);
            for (auto& buf : itdDelayR) buf.fill(0.0F);
            itdWriteIdx = 0U;
            writeIdx = 0U;
            roomDelay.fill(0.0F);
        }

        [[nodiscard]] inline float readFractionalItd(
            const std::array<float, kItdBufferSize>& buffer,
            const ItdTap& tap) const noexcept {
            const std::size_t idx0 = (itdWriteIdx - tap.frames) & kItdMask;
            const std::size_t idx1 = (idx0 - 1U) & kItdMask;
            return buffer[idx0] + tap.fraction * (buffer[idx1] - buffer[idx0]);
        }

        [[nodiscard]] inline float processPinna(
            float input,
            float& ic1eq,
            float& ic2eq,
            bool elevated) const noexcept {
            const float v3 = input - ic2eq;
            const float band = pinnaA1 * ic1eq + pinnaA2 * v3;
            const float low = ic2eq + pinnaA2 * ic1eq + pinnaA3 * v3;
            ic1eq = 2.0F * band - ic1eq;
            ic2eq = 2.0F * low - ic2eq;
            const float high = input - (pinnaK * band) - low;
            return elevated
                ? (high + low) + (0.62F * high) - (0.28F * band)
                : input - (0.48F * band) + (0.14F * high);
        }

        inline void renderBinauralPair(
            std::size_t pair,
            float inL,
            float inR,
            float& outBusL,
            float& outBusR) noexcept {
            itdDelayL[pair][itdWriteIdx] = inL;
            itdDelayR[pair][itdWriteIdx] = inR;

            const auto& itdTap = earDelays[pair];
            const float contraDelayedFromL = readFractionalItd(itdDelayL[pair], itdTap);
            const float contraDelayedFromR = readFractionalItd(itdDelayR[pair], itdTap);

            contraShadowR[pair] += headShadowAlpha * (contraDelayedFromL - contraShadowR[pair]);
            contraShadowL[pair] += headShadowAlpha * (contraDelayedFromR - contraShadowL[pair]);
            const float highDiffR = contraDelayedFromL - contraShadowR[pair];
            const float highDiffL = contraDelayedFromR - contraShadowL[pair];
            const float hfShadowFactor = (pair == 1U) ? 0.14F : (pair == 0U ? 0.24F : 0.32F);
            const float diffractedToR = contraShadowR[pair] + hfShadowFactor * highDiffR;
            const float diffractedToL = contraShadowL[pair] + hfShadowFactor * highDiffL;

            float shapedInL = inL;
            float shapedInR = inR;
            if (pair == 0U || pair == 3U) {
                rearShadowL[pair] += rearShadowAlpha * (inL - rearShadowL[pair]);
                rearShadowR[pair] += rearShadowAlpha * (inR - rearShadowR[pair]);
                const float rearBlend = (pair == 0U) ? 0.48F : 0.62F;
                shapedInL = rearShadowL[pair] + (inL - rearShadowL[pair]) * rearBlend;
                shapedInR = rearShadowR[pair] + (inR - rearShadowR[pair]) * rearBlend;
            }

            const bool elevated = (pair >= 2U);
            const float outIpsL = processPinna(shapedInL, pinnaIc1EqL[pair], pinnaIc2EqL[pair], elevated);
            const float outIpsR = processPinna(shapedInR, pinnaIc1EqR[pair], pinnaIc2EqR[pair], elevated);

            const float crossWeight = (pair == 1U) ? 0.26F : (pair == 0U ? 0.30F : 0.24F);
            outBusL += outIpsL + crossWeight * (diffractedToL - 0.65F * highDiffL);
            outBusR += outIpsR + crossWeight * (diffractedToR - 0.65F * highDiffR);
        }

        // A mirrored binaural room for decoded stereo, independent of codec or bitrate.
        inline void process(
            float& left,
            float& right,
            float wet,
            float strength,
            float vocalSeparation,
            bool preserveSpatialMix,
            float roomPosition,
            bool synthesizeBinauralBed = true) noexcept {
            const float intensity = wet * strength * (1.35F - 0.35F * strength);
            const float sep = std::clamp(vocalSeparation, kVocalSeparationMin, kVocalSeparationMax);
            const float mid = 0.5F * (left + right);
            const float side = 0.5F * (left - right);

            // Vocal-band energy steers both ears together. Keep the dry mid at
            // unity before headroom trim so the stereo fold-down stays intact.
            vocalLowState += vocalLowAlpha * (mid - vocalLowState);
            vocalHighState += vocalHighAlpha * (mid - vocalLowState - vocalHighState);
            midVocalEnv += vocalEnvAlpha * (std::abs(vocalHighState) - midVocalEnv);
            const float focus = std::clamp(3.0F * midVocalEnv, 0.0F, 1.0F) * sep;
            lowSideState += bassAlpha * (side - lowSideState);
            const float highSide = side - lowSideState;
            const float send = (preserveSpatialMix ? 0.40F : 1.0F) * intensity;
            const float width = (0.10F + 0.10F * sep) * (1.0F - 0.50F * focus);
            float spread = width * highSide - 0.10F * lowSideState;

            if (synthesizeBinauralBed) {
                const float position = std::clamp(roomPosition, 0.0F, 2.0F);
                const auto room = static_cast<std::size_t>(position);
                const auto& from = rooms[room];
                const auto& to = rooms[std::min(room + 1U, rooms.size() - 1U)];
                const float fraction = position - static_cast<float>(room);
                const auto reflection = [&](std::size_t a, std::size_t b) {
                    const float first = roomDelay[(writeIdx - a) & kDelayMask];
                    return first + fraction * (roomDelay[(writeIdx - b) & kDelayMask] - first);
                };
                const float late = reflection(from.late, to.late);
                const float rear = reflection(from.rear, to.rear);
                const float height = reflection(from.height, to.height);
                const float lateral = reflection(from.side, to.side);
                dampState += hfDampAlpha * (highSide + 0.14F * late - dampState);
                roomDelay[writeIdx] = dampState;
                writeIdx = (writeIdx + 1U) & kDelayMask;

                float busL = 0.0F, busR = 0.0F;
                renderBinauralPair(0U, rear, -rear, busL, busR);
                renderBinauralPair(1U, lateral, -lateral, busL, busR);
                renderBinauralPair(2U, height, -height, busL, busR);
                renderBinauralPair(3U, late, -late, busL, busR);
                itdWriteIdx = (itdWriteIdx + 1U) & kItdMask;
                spread += 0.5F * (busL - busR) * (0.065F - 0.035F * focus);
            }

            const float stagedSide = side + send * spread;
            const float trim = 1.0F - 0.085F * send;
            left = (mid + stagedSide) * trim;
            right = (mid - stagedSide) * trim;
        }

        inline void processMultichannelAtmos(
            std::array<float, kMaxChannels>& chOut,
            std::size_t channels,
            float wet,
            float strength,
            float vocalSeparation) noexcept {
            // Only apply the bed mapping to layouts with complete mirrored
            // pairs. Keep discrete center and LFE at their original positions.
            if (channels != 6U && channels != 8U && channels != 12U) return;
            process(chOut[0], chOut[1], wet, strength, vocalSeparation, true, 1.0F, false);
            const float intensity = wet * strength * (1.35F - 0.35F * strength);
            const std::size_t pairs = (channels - 4U) / 2U;
            float busL = 0.0F, busR = 0.0F;
            for (std::size_t pair = 0U; pair < pairs; ++pair) {
                float& left = chOut[4U + 2U * pair];
                float& right = chOut[5U + 2U * pair];
                // Retain the direct signal. Pinna filtering belongs only on
                // the low-level binaural send, so a dry fade has no phase jump.
                renderBinauralPair(pair, left, right, busL, busR);
                const float side = 0.5F * (left - right);
                float& low = surroundPairStates[pair];
                low += bassAlpha * (side - low);
                const float delta = (side - low) * (0.06F + 0.04F * vocalSeparation) * intensity;
                left += delta;
                right -= delta;
            }
            itdWriteIdx = (itdWriteIdx + 1U) & kItdMask;
            const float send = 0.12F * intensity / static_cast<float>(pairs);
            chOut[0] += busL * send;
            chOut[1] += busR * send;
        }

        inline void sanitizeState() noexcept {
            auto scrub = [](float& v) noexcept {
                if (!std::isfinite(v) || std::abs(v) < 1.0e-20F) v = 0.0F;
            };
            scrub(lowSideState);
            scrub(vocalLowState);
            scrub(vocalHighState);
            scrub(midVocalEnv);
            scrub(dampState);
            for (std::size_t i = 0; i < 4U; ++i) {
                scrub(surroundPairStates[i]);
                scrub(contraShadowL[i]);
                scrub(contraShadowR[i]);
                scrub(rearShadowL[i]);
                scrub(rearShadowR[i]);
                scrub(pinnaIc1EqL[i]);
                scrub(pinnaIc2EqL[i]);
                scrub(pinnaIc1EqR[i]);
                scrub(pinnaIc2EqR[i]);
            }
        }
    };

    SpatialImmersionStage spatialImmersion_{};
    std::atomic<float> targetSpatialBass_{0.0F}, targetSpatialTreble_{0.0F};
    float spatialBassMix_{0.0F}, spatialTrebleMix_{0.0F};
    float spatialBassAlpha_{0.0F}, spatialTrebleAlpha_{0.0F};
    std::array<float, kMaxChannels> spatialBassState_{}, spatialTrebleState_{};
    std::atomic<bool> targetSpatialImmersionEnabled_{false};
    std::atomic<float> targetSpatialImmersionStrength_{0.85F};
    std::atomic<float> targetHrtfHeadScale_{kHrtfHeadScaleDefault};
    std::atomic<float> targetVocalInstrumentSeparation_{kVocalSeparationDefault};
    std::atomic<std::uint32_t> targetHrtfHeadScaleRevision_{0};
    std::uint32_t appliedHrtfHeadScaleRevision_{0};
    float currentHrtfHeadScale_{kHrtfHeadScaleDefault};
    float appliedHrtfHeadScale_{kHrtfHeadScaleDefault};
    float currentSpatialWet_{0.0F};
    float currentSpatialStrength_{0.85F};
    float currentRoomPosition_{1.0F};
    float currentVocalSeparation_{kVocalSeparationDefault};
    ParametricEq parametricEq_{};

    void applyClarityTrim(std::size_t stage, float trimDb) noexcept;
};

}  // namespace neonsong::audio
