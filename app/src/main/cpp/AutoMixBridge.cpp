#include "AutoMixEngine.h"

#include <jni.h>
#include "NativeHandles.h"
#include <cstdint>
#include <new>

namespace {

using neonsong::audio::AutoMixEngine;
using neonsong::audio::AutoMixState;

neonsong::NativeHandles<AutoMixEngine, 2> handles;

auto fromHandle(jlong handle) noexcept {
    return handles.acquire(handle);
}

float* resolveStereoFloatBuffer(
    JNIEnv* env,
    jobject directBuffer,
    jint offsetBytes,
    jint frameCount) noexcept {
    if (directBuffer == nullptr || frameCount <= 0 || offsetBytes < 0) return nullptr;
    const jlong capacity = env->GetDirectBufferCapacity(directBuffer);
    auto* base = static_cast<std::uint8_t*>(env->GetDirectBufferAddress(directBuffer));
    if (base == nullptr || capacity < 0) return nullptr;
    const jlong bytesNeeded = static_cast<jlong>(offsetBytes) +
        static_cast<jlong>(frameCount) * 2LL * static_cast<jlong>(sizeof(float));
    if (capacity < bytesNeeded) return nullptr;
    std::uint8_t* ptr = base + offsetBytes;
    if ((reinterpret_cast<std::uintptr_t>(ptr) % alignof(float)) != 0U) return nullptr;
    return reinterpret_cast<float*>(ptr);
}

} // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_neonsong_app_playback_NativeAutoMixEngine_nativeCreate(
    JNIEnv*,
    jclass) {
    // MusicPlayer owns the cue and supplies the tempo from its background analysis.
    return handles.add(std::shared_ptr<AutoMixEngine>(new (std::nothrow) AutoMixEngine(true)));
}

JNIEXPORT void JNICALL
Java_com_neonsong_app_playback_NativeAutoMixEngine_nativeDestroy(
    JNIEnv*,
    jclass,
    jlong handle) {
    handles.erase(handle);
}

JNIEXPORT void JNICALL
Java_com_neonsong_app_playback_NativeAutoMixEngine_nativeConfigure(
    JNIEnv*,
    jclass,
    jlong handle,
    jdouble sampleRate) {
    auto engine = fromHandle(handle);
    if (engine != nullptr) {
        engine->configure(sampleRate);
    }
}

JNIEXPORT void JNICALL
Java_com_neonsong_app_playback_NativeAutoMixEngine_nativeSetEnabled(
    JNIEnv*,
    jclass,
    jlong handle,
    jboolean enabled) {
    auto engine = fromHandle(handle);
    if (engine != nullptr) {
        engine->setEnabled(enabled == JNI_TRUE);
    }
}

JNIEXPORT void JNICALL
Java_com_neonsong_app_playback_NativeAutoMixEngine_nativeSetBarMode(
    JNIEnv*,
    jclass,
    jlong handle,
    jint bars) {
    auto engine = fromHandle(handle);
    if (engine != nullptr) {
        engine->setBarMode(bars);
    }
}

JNIEXPORT void JNICALL
Java_com_neonsong_app_playback_NativeAutoMixEngine_nativeSetCurveType(
    JNIEnv*,
    jclass,
    jlong handle,
    jint curveType) {
    auto engine = fromHandle(handle);
    if (engine != nullptr) {
        engine->setCurveType(static_cast<int>(curveType));
    }
}

JNIEXPORT void JNICALL
Java_com_neonsong_app_playback_NativeAutoMixEngine_nativeSetEchoEnabled(
    JNIEnv*,
    jclass,
    jlong handle,
    jboolean enabled) {
    auto engine = fromHandle(handle);
    if (engine != nullptr) {
        engine->setEchoEnabled(enabled == JNI_TRUE);
    }
}

JNIEXPORT void JNICALL
Java_com_neonsong_app_playback_NativeAutoMixEngine_nativeSetAnalyzedBpms(
    JNIEnv*,
    jclass,
    jlong handle,
    jfloat deckABpm,
    jfloat deckBBpm) {
    auto engine = fromHandle(handle);
    if (engine != nullptr) {
        engine->setAnalyzedBpms(static_cast<float>(deckABpm), static_cast<float>(deckBBpm));
    }
}

JNIEXPORT void JNICALL
Java_com_neonsong_app_playback_NativeAutoMixEngine_nativeSetSkipLeadingSilenceTrim(
    JNIEnv*,
    jclass,
    jlong handle,
    jboolean skip) {
    auto engine = fromHandle(handle);
    if (engine != nullptr) {
        engine->setSkipLeadingSilenceTrim(skip == JNI_TRUE);
    }
}

JNIEXPORT void JNICALL
Java_com_neonsong_app_playback_NativeAutoMixEngine_nativeTriggerFadeNow(
    JNIEnv*,
    jclass,
    jlong handle) {
    auto engine = fromHandle(handle);
    if (engine != nullptr) {
        engine->triggerFadeNow();
    }
}

JNIEXPORT void JNICALL
Java_com_neonsong_app_playback_NativeAutoMixEngine_nativeTriggerFadeBars(
    JNIEnv*,
    jclass,
    jlong handle,
    jint bars) {
    auto engine = fromHandle(handle);
    if (engine != nullptr) {
        engine->triggerFadeBars(static_cast<int>(bars));
    }
}

JNIEXPORT void JNICALL
Java_com_neonsong_app_playback_NativeAutoMixEngine_nativeTriggerFadeDurationMs(
    JNIEnv*,
    jclass,
    jlong handle,
    jlong durationMs) {
    auto engine = fromHandle(handle);
    if (engine != nullptr) {
        engine->triggerFadeDurationMs(static_cast<std::int64_t>(durationMs));
    }
}

JNIEXPORT void JNICALL
Java_com_neonsong_app_playback_NativeAutoMixEngine_nativeReset(
    JNIEnv*,
    jclass,
    jlong handle) {
    auto engine = fromHandle(handle);
    if (engine != nullptr) {
        engine->reset();
    }
}

JNIEXPORT jint JNICALL
Java_com_neonsong_app_playback_NativeAutoMixEngine_nativeWriteDeckBPcm(
    JNIEnv* env,
    jclass,
    jlong handle,
    jobject directBuffer,
    jint offsetBytes,
    jint frameCount) {
    auto engine = fromHandle(handle);
    const float* pcm = resolveStereoFloatBuffer(env, directBuffer, offsetBytes, frameCount);
    if (engine == nullptr || pcm == nullptr) return 0;
    return static_cast<jint>(engine->writeDeckBPcm(pcm, static_cast<std::size_t>(frameCount)));
}

JNIEXPORT void JNICALL
Java_com_neonsong_app_playback_NativeAutoMixEngine_nativeProcess(
    JNIEnv* env,
    jclass,
    jlong handle,
    jobject directBuffer,
    jint offsetBytes,
    jint frameCount) {
    auto engine = fromHandle(handle);
    float* pcm = resolveStereoFloatBuffer(env, directBuffer, offsetBytes, frameCount);
    if (engine == nullptr || pcm == nullptr) return;
    engine->process(pcm, static_cast<std::size_t>(frameCount));
}

JNIEXPORT jint JNICALL
Java_com_neonsong_app_playback_NativeAutoMixEngine_nativeGetState(
    JNIEnv*,
    jclass,
    jlong handle) {
    auto engine = fromHandle(handle);
    return (engine != nullptr) ? static_cast<jint>(engine->getState()) : 0;
}

JNIEXPORT jfloat JNICALL
Java_com_neonsong_app_playback_NativeAutoMixEngine_nativeGetTransitionProgress(
    JNIEnv*,
    jclass,
    jlong handle) {
    auto engine = fromHandle(handle);
    return (engine != nullptr) ? engine->getTransitionProgress() : 0.0F;
}

JNIEXPORT jlong JNICALL
Java_com_neonsong_app_playback_NativeAutoMixEngine_nativeGetDeckBLeadingTrimFrames(
    JNIEnv*,
    jclass,
    jlong handle) {
    auto engine = fromHandle(handle);
    return (engine != nullptr) ? static_cast<jlong>(engine->getDeckBLeadingTrimFrames()) : 0L;
}

JNIEXPORT jfloat JNICALL
Java_com_neonsong_app_playback_NativeAutoMixEngine_nativeGetDeckABpm(
    JNIEnv*,
    jclass,
    jlong handle) {
    auto engine = fromHandle(handle);
    return (engine != nullptr) ? engine->getDeckABpm() : 120.0F;
}

JNIEXPORT jfloat JNICALL
Java_com_neonsong_app_playback_NativeAutoMixEngine_nativeGetDeckBBpm(
    JNIEnv*,
    jclass,
    jlong handle) {
    auto engine = fromHandle(handle);
    return (engine != nullptr) ? engine->getDeckBBpm() : 120.0F;
}

} // extern "C"
