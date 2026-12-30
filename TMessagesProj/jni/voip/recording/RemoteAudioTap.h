#ifndef CALL_RECORDING_REMOTE_AUDIO_TAP_H
#define CALL_RECORDING_REMOTE_AUDIO_TAP_H

#include "broadcast/BroadcastSpscQueue.h"

#include <algorithm>
#include <array>
#include <atomic>
#include <cstddef>
#include <cstdint>
#include <cstring>
#include <memory>
#include <vector>

namespace call_recording {

class RemoteAudioTap {
public:
    static constexpr size_t kCapacity = 256;

    void start() {
        discardQueued();
        _active.store(true, std::memory_order_release);
    }

    void stop() {
        _active.store(false, std::memory_order_release);
    }

    bool isActive() const {
        return _active.load(std::memory_order_acquire);
    }

    void onPlayback(const int16_t *samples, size_t frames, size_t channels, uint32_t sampleRate, int64_t timeNs) {
        if (!isActive() || samples == nullptr || channels == 0 || sampleRate == 0) {
            return;
        }
        for (size_t offset = 0; offset < frames; offset += kBlockSamples) {
            Block block;
            block.timeNs = timeNs + (int64_t) (offset * kNanosPerSecond / sampleRate);
            block.sampleRate = (int32_t) sampleRate;
            block.count = (int32_t) std::min(kBlockSamples, frames - offset);
            for (size_t i = 0; i < (size_t) block.count; i++) {
                block.samples[i] = mixFrame(samples + (offset + i) * channels, channels);
            }
            _queue.push(block);
        }
    }

    std::vector<uint8_t> drain() {
        std::vector<uint8_t> packed;
        Block block;
        for (size_t i = 0; i < kCapacity && _queue.pop(block); i++) {
            const size_t samplesSize = (size_t) block.count * sizeof(int16_t);
            const size_t at = packed.size();
            packed.resize(at + kHeaderSize + samplesSize);
            uint8_t *out = packed.data() + at;
            std::memcpy(out, &block.timeNs, sizeof(block.timeNs));
            std::memcpy(out + 8, &block.sampleRate, sizeof(block.sampleRate));
            std::memcpy(out + 12, &block.count, sizeof(block.count));
            std::memcpy(out + kHeaderSize, block.samples.data(), samplesSize);
        }
        return packed;
    }

private:
    static constexpr size_t kBlockSamples = 480;
    static constexpr size_t kHeaderSize = 16;
    static constexpr uint64_t kNanosPerSecond = 1000000000;

    struct Block {
        int64_t timeNs;
        int32_t sampleRate;
        int32_t count;
        std::array<int16_t, kBlockSamples> samples;
    };

    static int16_t mixFrame(const int16_t *frame, size_t channels) {
        int32_t sum = 0;
        for (size_t c = 0; c < channels; c++) {
            sum += frame[c];
        }
        return (int16_t) (sum / (int32_t) channels);
    }

    void discardQueued() {
        Block block;
        while (_queue.pop(block)) {
        }
    }

    broadcast_audio::SpscQueue<Block, kCapacity> _queue;
    std::atomic<bool> _active{false};
};

} // namespace call_recording

#endif
