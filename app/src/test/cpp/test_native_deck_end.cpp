#include "AudioEngine.h"

#include <array>
#include <chrono>
#include <cstdio>
#include <thread>

using namespace neonsong::audio;
using namespace std::chrono_literals;

int main() {
    AudioEngine engine;
    if (!engine.start()) {
        std::fprintf(stderr, "Could not open AAudio output\n");
        return 1;
    }
    // A track shorter than a WSOLA window leaves its entire tail in the
    // stretcher after the callback consumes the last PCM from the ring.
    constexpr std::size_t frames = 128;
    std::array<float, frames * 2> silence{};
    for (int deck : {AudioEngine::kDeckA, AudioEngine::kDeckB}) {
        engine.setDeckTimeRatio(deck, 1.25F);
        engine.setDeckPlaying(deck, true);
        engine.setCrossfadeProgress(static_cast<float>(deck));
        if (engine.writeDeckPcm(deck, silence.data(), frames, PcmFormat::Float32,
                                engine.outputSampleRate(), 2) != frames) return 1;
        engine.drainDeckResampler(deck);
        const auto deadline = std::chrono::steady_clock::now() + 2s;
        while (engine.deckBufferedFrames(deck) || !engine.isDeckWsolaDrained(deck)) {
            if (std::chrono::steady_clock::now() >= deadline) {
                std::fprintf(stderr, "Deck %d stalled with %zu ring frames, WSOLA drained=%d\n",
                             deck, engine.deckBufferedFrames(deck), engine.isDeckWsolaDrained(deck));
                return 1;
            }
            std::this_thread::sleep_for(5ms);
        }
        if (!engine.deckFramesRendered(deck)) return 1;
        engine.setDeckPlaying(deck, false);
    }
    std::puts("Both decks rendered and drained their final WSOLA frames");
}
