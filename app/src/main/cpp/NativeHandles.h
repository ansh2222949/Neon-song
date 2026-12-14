#pragma once

#include <jni.h>
#include <array>
#include <cstdint>
#include <memory>
#include <mutex>
#include <utility>

namespace neonsong {

// IDs encode a bridge type, generation and slot, never an address. Taking a
// lease is O(1) and does not allocate. Release invalidates the ID immediately,
// while a concurrent JNI call can safely finish before the object is destroyed.
template<class T, unsigned Kind>
class NativeHandles {
    static_assert(Kind > 0 && Kind < 16);
    struct Slot {
        jlong id = 0;
        std::shared_ptr<T> value;
    };
    std::array<Slot, 256> slots_{};
    std::uint64_t generation_ = 0;
    std::mutex lock_;

public:
    jlong add(std::shared_ptr<T> value) {
        if (!value) return 0;
        std::lock_guard<std::mutex> lock(lock_);
        for (std::size_t i = 0; i < slots_.size(); ++i) {
            auto& slot = slots_[i];
            if (slot.value) continue;
            if (++generation_ >= (1ULL << 51)) generation_ = 1;
            slot.id = static_cast<jlong>((generation_ << 12) | (Kind << 8) | i);
            slot.value = std::move(value);
            return slot.id;
        }
        return 0;
    }

    std::shared_ptr<T> acquire(jlong id) {
        std::lock_guard<std::mutex> lock(lock_);
        auto& slot = slots_[id & 0xff];
        return id > 0 && slot.id == id ? slot.value : nullptr;
    }

    void erase(jlong id) {
        // Destroy outside the lock: stopping an audio engine may block.
        std::shared_ptr<T> retired;
        std::lock_guard<std::mutex> lock(lock_);
        auto& slot = slots_[id & 0xff];
        if (id <= 0 || slot.id != id) return;
        retired.swap(slot.value);
        slot.id = 0;
    }
};

}  // namespace neonsong
