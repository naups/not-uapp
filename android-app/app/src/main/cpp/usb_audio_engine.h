#pragma once

#include <linux/usbdevice_fs.h>
#include <poll.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include <algorithm>
#include <atomic>
#include <condition_variable>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

#include "peq_dsp.h"
#include "sha256.h"

struct StreamHasher {
    Sha256 full;
    Sha256 early;
    std::string fullHex;
    std::string earlyHex;
    std::atomic<uint64_t> bytes{0};

    void reset() {
        full.init();
        early.init();
        fullHex.clear();
        earlyHex.clear();
        bytes.store(0);
    }

    void update(const uint8_t* ptr, size_t len, uint64_t fullLimit, uint64_t earlyLimit) {
        uint64_t cur = bytes.load();
        if (cur < earlyLimit && earlyHex.empty()) {
            size_t takeEarly = (size_t)std::min<uint64_t>(len, earlyLimit - cur);
            early.update(ptr, takeEarly);
            if (cur + takeEarly >= earlyLimit) earlyHex = early.finalHex();
        }
        if (cur >= fullLimit) return;
        size_t take = (size_t)std::min<uint64_t>(len, fullLimit - cur);
        full.update(ptr, take);
        bytes.store(cur + take);
    }
};

struct UsbSlot {
    struct usbdevfs_urb* urb = nullptr;
    uint8_t* buf = nullptr;
    size_t bufCap = 0;
    bool inFlight = false;
};

struct UsbEngine {
    std::mutex lifecycleMu;
    std::mutex mu;
    std::condition_variable cv;

    int usbFd = -1;
    int endpoint = 0x07;
    std::atomic<int> sampleRate{48000};
    int channels = 2;
    std::atomic<int> subslotBytes{2};
    int maxPacketSize = 248;
    int packetsPerSec = 8000;
    int packetsPerUrb = 32;

    std::vector<uint8_t> ring;
    size_t ringCap = 0;
    size_t ringRead = 0;
    size_t ringWrite = 0;
    size_t ringAvail = 0;

    std::atomic<bool> running{false};
    std::atomic<bool> stopReq{false};
    std::atomic<bool> disconnected{false};
    std::atomic<bool> paused{false};
    std::atomic<bool> eofFlag{false};
    std::atomic<int64_t> pendingSeekFrame{-1};
    std::atomic<uint64_t> playbackBaseFrame{0};
    std::atomic<uint64_t> framesPlayedSinceBase{0};
    std::atomic<uint64_t> urbsSubmitted{0};
    std::atomic<uint64_t> urbErrors{0};
    std::atomic<uint64_t> underruns{0};
    std::atomic<uint64_t> framesSubmitted{0};
    std::atomic<uint64_t> hashLimitBytes{0};
    std::atomic<uint64_t> earlyHashLimitBytes{0};
    std::atomic<uint64_t> nonZeroLowBits{0};

    // Lock ordering: always acquire mu before hashMu when nesting.
    std::mutex hashMu;
    std::atomic<uint64_t> hashGeneration{0};
    StreamHasher decHasher;
    StreamHasher usbHasher;

    std::mutex peqMu;
    std::atomic<bool> peqEnabled{false};
    std::atomic<uint64_t> peqGeneration{0};
    std::atomic<bool> peqResetPending{false};
    float peqGainsDb[PeqChain::NUM_BANDS] = {0.0f, 0.0f, 0.0f, 0.0f, 0.0f};

    std::thread pumpThread;
    std::thread fileThread;
    std::atomic<bool> decodingActive{false};
    std::atomic<uint64_t> totalSrcFrames{0};
    std::atomic<uint64_t> decodedFrames{0};
    std::atomic<int> srcBitsPerSample{16};

    std::vector<int16_t> writeS16Scratch;
    std::vector<uint8_t> writePackedScratch;

    void setPeq(bool enabled, const float gains[PeqChain::NUM_BANDS]);
    void initRing(size_t bytes);
    void resetHashesLocked(uint64_t fullLimitBytes, uint64_t earlyLimitBytes);
    void resetHashes(uint64_t fullLimitBytes, uint64_t earlyLimitBytes);
    void clearRingAndResetHashes();
    void flushForStreamSeek();
    size_t pushRing(const uint8_t* data, size_t len, uint64_t* outLowBits = nullptr, int srcBits = 16);
    size_t popRingForUrb(uint8_t* dst, size_t len, size_t frameBytes, uint64_t* outHashGen = nullptr);
    void prepareSessionLocked(
        int fd, int ep, int sr, int subslot, int maxPkt, int pps, int srcBits, uint64_t hashFramesLimit
    );
    void pumpLoop(int silenceLeadUrbs, uint64_t stopAfterFrames, bool allowPeq);
    void stopAllLocked();
    void stopAll();
};

extern UsbEngine gEngine;

bool isValidStreamParams(int usbFd, int sampleRate, int subslotBytes, int maxPacketSize, int packetsPerSec);
