#include "TestRunner.h"
#include "recording/RemoteAudioTap.h"

#include <cstring>
#include <thread>

using call_recording::RemoteAudioTap;

namespace {

struct Block {
    int64_t timeNs;
    int32_t sampleRate;
    std::vector<int16_t> samples;
};

std::vector<Block> parse(std::vector<uint8_t> const &packed) {
    std::vector<Block> blocks;
    size_t at = 0;
    while (at + 16 <= packed.size()) {
        Block block;
        int32_t count = 0;
        std::memcpy(&block.timeNs, packed.data() + at, 8);
        std::memcpy(&block.sampleRate, packed.data() + at + 8, 4);
        std::memcpy(&count, packed.data() + at + 12, 4);
        at += 16;
        if (count < 0 || at + (size_t) count * 2 > packed.size()) {
            break;
        }
        block.samples.resize((size_t) count);
        std::memcpy(block.samples.data(), packed.data() + at, (size_t) count * 2);
        at += (size_t) count * 2;
        blocks.push_back(std::move(block));
    }
    return blocks;
}

} // namespace

TEST(inactiveTapKeepsNothing) {
    auto tap = std::make_unique<RemoteAudioTap>();
    const int16_t samples[] = {1, 2, 3};
    tap->onPlayback(samples, 3, 1, 48000, 5);
    EXPECT_TRUE(tap->drain().empty());
}

TEST(blockKeepsTimeRateAndSamples) {
    auto tap = std::make_unique<RemoteAudioTap>();
    tap->start();
    const int16_t samples[] = {1, -2, 3};
    tap->onPlayback(samples, 3, 1, 16000, 123456789012LL);
    const auto blocks = parse(tap->drain());
    EXPECT_EQ((size_t) 1, blocks.size());
    if (blocks.size() == 1) {
        EXPECT_EQ(123456789012LL, (long long) blocks[0].timeNs);
        EXPECT_EQ(16000, blocks[0].sampleRate);
        EXPECT_TRUE(blocks[0].samples == std::vector<int16_t>({1, -2, 3}));
    }
    EXPECT_TRUE(tap->drain().empty());
}

TEST(stereoIsMixedWithoutOverflow) {
    auto tap = std::make_unique<RemoteAudioTap>();
    tap->start();
    const int16_t samples[] = {32767, 32767, -32768, -32768, 100, 200};
    tap->onPlayback(samples, 3, 2, 48000, 0);
    const auto blocks = parse(tap->drain());
    EXPECT_EQ((size_t) 1, blocks.size());
    if (blocks.size() == 1) {
        EXPECT_TRUE(blocks[0].samples == std::vector<int16_t>({32767, -32768, 150}));
    }
}

TEST(longBlockIsSplitWithAdvancingTime) {
    auto tap = std::make_unique<RemoteAudioTap>();
    tap->start();
    const std::vector<int16_t> samples(960, 7);
    tap->onPlayback(samples.data(), 960, 1, 48000, 1000);
    const auto blocks = parse(tap->drain());
    EXPECT_EQ((size_t) 2, blocks.size());
    if (blocks.size() == 2) {
        EXPECT_EQ((size_t) 480, blocks[1].samples.size());
        EXPECT_EQ(10001000LL, (long long) blocks[1].timeNs);
    }
}

TEST(overflowDropsNewBlocksAndRecovers) {
    auto tap = std::make_unique<RemoteAudioTap>();
    tap->start();
    const int16_t sample = 1;
    for (int i = 0; i < 1000; i++) {
        tap->onPlayback(&sample, 1, 1, 48000, i);
    }
    const auto blocks = parse(tap->drain());
    EXPECT_EQ(RemoteAudioTap::kCapacity, blocks.size());
    EXPECT_EQ(0LL, (long long) (blocks.empty() ? -1 : blocks[0].timeNs));
    tap->onPlayback(&sample, 1, 1, 48000, 5000);
    EXPECT_EQ((size_t) 1, parse(tap->drain()).size());
}

TEST(restartForgetsOldAudio) {
    auto tap = std::make_unique<RemoteAudioTap>();
    tap->start();
    const int16_t sample = 1;
    tap->onPlayback(&sample, 1, 1, 48000, 1);
    tap->stop();
    tap->onPlayback(&sample, 1, 1, 48000, 2);
    tap->start();
    EXPECT_TRUE(tap->drain().empty());
}

TEST(invalidInputIsIgnored) {
    auto tap = std::make_unique<RemoteAudioTap>();
    tap->start();
    const int16_t sample = 1;
    tap->onPlayback(nullptr, 1, 1, 48000, 0);
    tap->onPlayback(&sample, 1, 0, 48000, 0);
    tap->onPlayback(&sample, 1, 1, 0, 0);
    tap->onPlayback(&sample, 0, 1, 48000, 0);
    EXPECT_TRUE(tap->drain().empty());
}

TEST(concurrentBlocksArriveWholeAndInOrder) {
    auto tap = std::make_unique<RemoteAudioTap>();
    tap->start();
    std::atomic<bool> done{false};
    std::thread producer([&] {
        for (int i = 0; i < 20000; i++) {
            const std::vector<int16_t> samples(480, (int16_t) i);
            tap->onPlayback(samples.data(), 480, 1, 48000, i);
        }
        done = true;
    });
    int64_t last = -1;
    bool intact = true;
    size_t received = 0;
    bool finished = false;
    while (!finished) {
        finished = done;
        for (auto const &block : parse(tap->drain())) {
            intact = intact && block.timeNs > last && block.samples.size() == 480;
            for (int16_t sample : block.samples) {
                intact = intact && sample == (int16_t) block.timeNs;
            }
            last = block.timeNs;
            received++;
        }
    }
    producer.join();
    EXPECT_TRUE(intact);
    EXPECT_TRUE(received > 0);
}

int main() {
    return voip_test::runAll();
}
