#include "usb_audio_engine.h"

#include <android/log.h>
#include <errno.h>
#include <functional>
#include <sys/ioctl.h>
#include <sys/resource.h>

#define TAG "NotUappNative"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

#ifndef USBDEVFS_URB_ISO_ASAP
#define USBDEVFS_URB_ISO_ASAP 0x02
#endif

static constexpr int NUM_URBS = 16;

UsbEngine gEngine;

bool isValidStreamParams(int usbFd, int sampleRate, int subslotBytes, int maxPacketSize, int packetsPerSec) {
    if (usbFd < 0 || sampleRate <= 0 || packetsPerSec <= 0 || maxPacketSize <= 0) return false;
    if (subslotBytes != 2 && subslotBytes != 3 && subslotBytes != 4) return false;
    return maxPacketSize >= 2 * subslotBytes;
}

static UsbSlot* resolveValidSlot(std::vector<UsbSlot>& slots, void* usercontext) {
    for (auto& slot : slots) {
        if (&slot == usercontext) return &slot;
    }
    return nullptr;
}

static int reapCompletedUrbs(
    int usbFd,
    std::vector<UsbSlot>& slots,
    int& inFlight,
    std::atomic<uint64_t>& urbErrors,
    const std::function<void(UsbSlot&)>& onSlotReaped = {}
) {
    errno = 0;
    struct usbdevfs_urb* reaped = nullptr;
    while (ioctl(usbFd, USBDEVFS_REAPURBNDELAY, &reaped) == 0 && reaped != nullptr) {
        UsbSlot* slot = resolveValidSlot(slots, reaped->usercontext);
        if (!slot) {
            LOGE("Ignoring stale/foreign reaped URB usercontext=%p", reaped->usercontext);
            continue;
        }
        if (reaped->status != 0 || reaped->error_count > 0) {
            urbErrors.fetch_add(1);
        }
        if (slot->inFlight) {
            slot->inFlight = false;
            inFlight--;
        }
        if (onSlotReaped) onSlotReaped(*slot);
    }
    return errno;
}

void UsbEngine::setPeq(bool enabled, const float gains[PeqChain::NUM_BANDS]) {
    std::lock_guard<std::mutex> lk(peqMu);
    bool wasEnabled = peqEnabled.load(std::memory_order_relaxed);
    for (int i = 0; i < PeqChain::NUM_BANDS; ++i) {
        peqGainsDb[i] = std::max(-6.0f, std::min(6.0f, gains[i]));
    }
    if (enabled && !wasEnabled) {
        peqResetPending.store(true, std::memory_order_release);
    }
    peqEnabled.store(enabled, std::memory_order_release);
    peqGeneration.fetch_add(1, std::memory_order_release);
}

void UsbEngine::initRing(size_t bytes) {
    std::lock_guard<std::mutex> lk(mu);
    ring.assign(bytes, 0);
    ringCap = bytes;
    ringRead = 0;
    ringWrite = 0;
    ringAvail = 0;
}

void UsbEngine::resetHashesLocked(uint64_t fullLimitBytes, uint64_t earlyLimitBytes) {
    hashGeneration.fetch_add(1, std::memory_order_release);
    decHasher.reset();
    usbHasher.reset();
    nonZeroLowBits.store(0);
    hashLimitBytes.store(fullLimitBytes);
    earlyHashLimitBytes.store(earlyLimitBytes);
}

void UsbEngine::resetHashes(uint64_t fullLimitBytes, uint64_t earlyLimitBytes) {
    std::lock_guard<std::mutex> lk(hashMu);
    resetHashesLocked(fullLimitBytes, earlyLimitBytes);
}

void UsbEngine::clearRingAndResetHashes() {
    std::lock_guard<std::mutex> lk(mu);
    ringRead = 0;
    ringWrite = 0;
    ringAvail = 0;
    {
        std::lock_guard<std::mutex> hlk(hashMu);
        resetHashesLocked(hashLimitBytes.load(), earlyHashLimitBytes.load());
    }
    cv.notify_all();
}

void UsbEngine::flushForStreamSeek() {
    clearRingAndResetHashes();
    peqResetPending.store(true, std::memory_order_release);
}

size_t UsbEngine::pushRing(const uint8_t* data, size_t len, uint64_t* outLowBits, int srcBits) {
    size_t offset = 0;
    bool lowBitsAdded = false;
    while (offset < len && !stopReq.load() && running.load() && pendingSeekFrame.load() < 0) {
        std::unique_lock<std::mutex> lk(mu);
        cv.wait(lk, [&] {
            return (ringCap - ringAvail) > 0 || stopReq.load() || !running.load() || pendingSeekFrame.load() >= 0;
        });
        if (stopReq.load() || !running.load() || pendingSeekFrame.load() >= 0) break;
        size_t freeSpace = ringCap - ringAvail;
        size_t chunk = std::min(len - offset, freeSpace);
        size_t first = std::min(chunk, ringCap - ringWrite);
        memcpy(&ring[ringWrite], data + offset, first);
        if (chunk > first) memcpy(&ring[0], data + offset + first, chunk - first);
        ringWrite = (ringWrite + chunk) % ringCap;
        ringAvail += chunk;
        {
            std::lock_guard<std::mutex> hlk(hashMu);
            decHasher.update(data + offset, chunk, hashLimitBytes.load(), earlyHashLimitBytes.load());
        }
        offset += chunk;
        if (!lowBitsAdded && outLowBits && srcBits >= 24 && offset == len) {
            nonZeroLowBits.fetch_add(*outLowBits);
            lowBitsAdded = true;
        }
        cv.notify_all();
    }
    return offset;
}

size_t UsbEngine::popRingForUrb(uint8_t* dst, size_t len, size_t frameBytes, uint64_t* outHashGen) {
    std::lock_guard<std::mutex> lk(mu);
    if (outHashGen) *outHashGen = hashGeneration.load(std::memory_order_acquire);
    size_t take = 0;
    if (eofFlag.load()) {
        if (ringAvail < frameBytes) {
            ringRead = (ringRead + ringAvail) % ringCap;
            ringAvail = 0;
            cv.notify_all();
            return 0;
        }
        take = std::min(len, (ringAvail / frameBytes) * frameBytes);
    } else {
        if (ringAvail < len) return 0;
        take = len;
    }
    size_t first = std::min(take, ringCap - ringRead);
    memcpy(dst, &ring[ringRead], first);
    if (take > first) memcpy(dst + first, &ring[0], take - first);
    ringRead = (ringRead + take) % ringCap;
    ringAvail -= take;
    cv.notify_all();
    return take;
}

void UsbEngine::prepareSessionLocked(
    int fd, int ep, int sr, int subslot, int maxPkt, int pps, int srcBits, uint64_t hashFramesLimit
) {
    stopAllLocked();
    usbFd = fd;
    endpoint = ep;
    sampleRate.store(sr);
    channels = 2;
    subslotBytes.store(subslot);
    maxPacketSize = maxPkt;
    packetsPerSec = pps;
    packetsPerUrb = (pps >= 8000) ? 32 : 8;
    urbsSubmitted.store(0);
    urbErrors.store(0);
    underruns.store(0);
    framesSubmitted.store(0);
    playbackBaseFrame.store(0);
    framesPlayedSinceBase.store(0);
    decodedFrames.store(0);
    totalSrcFrames.store(0);
    srcBitsPerSample.store(srcBits);
    stopReq.store(false);
    disconnected.store(false);
    paused.store(false);
    pendingSeekFrame.store(-1);
    eofFlag.store(false);

    const uint64_t bytesPerFrame = 2ULL * (uint64_t)subslot;
    const uint64_t fullHashBytes = hashFramesLimit * bytesPerFrame;
    const uint64_t earlyHashBytes = std::min<uint64_t>(hashFramesLimit, (uint64_t)sr) * bytesPerFrame;
    resetHashes(fullHashBytes, earlyHashBytes);
    initRing(512 * 1024);
}

void UsbEngine::pumpLoop(int silenceLeadUrbs, uint64_t stopAfterFrames, bool allowPeq) {
    setpriority(PRIO_PROCESS, 0, -16);
    const int sr = sampleRate.load();
    const int subslot = subslotBytes.load();
    const int frameBytes = channels * subslot;
    const uint32_t maxAligned = ((uint32_t)maxPacketSize / (uint32_t)frameBytes) * (uint32_t)frameBytes;
    const size_t maxSlotBytes = (size_t)packetsPerUrb * (size_t)maxAligned;

    std::vector<UsbSlot> slots(NUM_URBS);
    bool allocOk = true;
    for (int i = 0; i < NUM_URBS; ++i) {
        slots[i].urb = (struct usbdevfs_urb*)calloc(
            1, sizeof(struct usbdevfs_urb) + packetsPerUrb * sizeof(struct usbdevfs_iso_packet_desc));
        slots[i].bufCap = maxSlotBytes;
        slots[i].buf = (uint8_t*)calloc(1, maxSlotBytes);
        if (!slots[i].urb || !slots[i].buf) {
            allocOk = false;
            break;
        }
    }
    if (!allocOk) {
        LOGE("Failed to allocate USB URB slots");
        for (int i = 0; i < NUM_URBS; ++i) {
            free(slots[i].urb);
            free(slots[i].buf);
        }
        stopReq.store(true);
        running.store(false);
        cv.notify_all();
        return;
    }

    PeqChain localPeq;
    uint64_t seenPeqGen = UINT64_MAX;
    localPeq.resetState();

    uint32_t acc = 0;
    uint64_t localFrames = 0;
    int inFlight = 0;
    bool startAudioCounted = false;
    bool abnormalExit = false;

    auto fillAndSubmit = [&](UsbSlot& slot, bool forceSilence) -> bool {
        uint32_t totalBytes = 0;
        for (int p = 0; p < packetsPerUrb; ++p) {
            acc += (uint32_t)sr;
            uint32_t f = acc / (uint32_t)packetsPerSec;
            acc %= (uint32_t)packetsPerSec;
            uint32_t b = f * (uint32_t)frameBytes;
            if (b > maxAligned) {
                b = maxAligned;
                f = b / (uint32_t)frameBytes;
            }
            slot.urb->iso_frame_desc[p].length = b;
            slot.urb->iso_frame_desc[p].actual_length = 0;
            slot.urb->iso_frame_desc[p].status = 0;
            totalBytes += b;
        }

        const bool emitSilence = forceSilence || paused.load();
        bool consumedAudio = false;
        uint32_t consumedFrames = 0;
        if (emitSilence) {
            memset(slot.buf, 0, totalBytes);
        } else {
            uint64_t poppedHashGen = 0;
            size_t got = popRingForUrb(slot.buf, totalBytes, (size_t)frameBytes, &poppedHashGen);
            if (got == 0) {
                memset(slot.buf, 0, totalBytes);
                if (!eofFlag.load() && startAudioCounted) underruns.fetch_add(1);
            } else {
                if (got < totalBytes) memset(slot.buf + got, 0, totalBytes - got);
                startAudioCounted = true;
                consumedAudio = true;
                consumedFrames = (uint32_t)(got / (size_t)frameBytes);
                if (allowPeq && peqEnabled.load(std::memory_order_acquire)) {
                    const uint64_t gen = peqGeneration.load(std::memory_order_acquire);
                    if (gen != seenPeqGen) {
                        float localGains[PeqChain::NUM_BANDS];
                        {
                            std::lock_guard<std::mutex> lk(peqMu);
                            memcpy(localGains, peqGainsDb, sizeof(localGains));
                        }
                        localPeq.configure(sr, localGains);
                        seenPeqGen = gen;
                    }
                    if (peqResetPending.exchange(false, std::memory_order_acq_rel)) {
                        localPeq.resetState();
                    }
                    localPeq.processBufferInPlace(slot.buf, totalBytes, channels, subslot);
                }
                std::lock_guard<std::mutex> hlk(hashMu);
                if (poppedHashGen == hashGeneration.load(std::memory_order_acquire)) {
                    usbHasher.update(slot.buf, got, hashLimitBytes.load(), earlyHashLimitBytes.load());
                }
            }
        }

        slot.urb->type = USBDEVFS_URB_TYPE_ISO;
        slot.urb->flags = USBDEVFS_URB_ISO_ASAP;
        slot.urb->endpoint = (unsigned char)endpoint;
        slot.urb->status = 0;
        slot.urb->start_frame = 0;
        slot.urb->number_of_packets = packetsPerUrb;
        slot.urb->error_count = 0;
        slot.urb->actual_length = 0;
        slot.urb->buffer = slot.buf;
        slot.urb->buffer_length = (int)totalBytes;
        slot.urb->usercontext = &slot;

        if (ioctl(usbFd, USBDEVFS_SUBMITURB, slot.urb) < 0) {
            int err = errno;
            LOGE("USBDEVFS_SUBMITURB failed: errno=%d (%s)", err, strerror(err));
            if (err == ENODEV || err == ESHUTDOWN || err == EBADF) disconnected.store(true);
            urbErrors.fetch_add(1);
            abnormalExit = true;
            return false;
        }
        slot.inFlight = true;
        inFlight++;
        urbsSubmitted.fetch_add(1);
        if (!emitSilence && consumedAudio) {
            localFrames += consumedFrames;
            framesSubmitted.store(localFrames);
            framesPlayedSinceBase.fetch_add(consumedFrames);
        }
        return true;
    };

    for (int i = 0; i < NUM_URBS; ++i) {
        if (!fillAndSubmit(slots[i], i < silenceLeadUrbs)) break;
    }

    while (!stopReq.load() && !abnormalExit && inFlight > 0) {
        if (stopAfterFrames > 0 && localFrames >= stopAfterFrames) break;
        if (eofFlag.load() && !paused.load()) {
            std::lock_guard<std::mutex> lk(mu);
            if (ringAvail < (size_t)frameBytes) break;
        }

        struct pollfd pfd = { usbFd, POLLOUT, 0 };
        int pr = poll(&pfd, 1, 15);
        if (pr < 0 && errno == EINTR) continue;
        if (pr < 0) {
            int err = errno;
            if (err == ENODEV || err == ESHUTDOWN || err == EBADF) disconnected.store(true);
            urbErrors.fetch_add(1);
            abnormalExit = true;
            break;
        }

        int reapErr = reapCompletedUrbs(usbFd, slots, inFlight, urbErrors, [&](UsbSlot& slot) {
            if (!stopReq.load() && (stopAfterFrames == 0 || localFrames < stopAfterFrames)) {
                if (!fillAndSubmit(slot, false)) stopReq.store(true);
            }
        });
        if (reapErr != EAGAIN && reapErr != 0 && !stopReq.load() && pr > 0) {
            if (reapErr == ENODEV || reapErr == ESHUTDOWN || reapErr == EBADF) {
                LOGE("USB device disconnected during reap: errno=%d", reapErr);
                disconnected.store(true);
                stopReq.store(true);
                abnormalExit = true;
            }
        }
    }

    for (int pass = 0; pass < 40 && inFlight > 0; ++pass) {
        reapCompletedUrbs(usbFd, slots, inFlight, urbErrors);
        if (inFlight <= 0) break;
        struct pollfd pfd = { usbFd, POLLOUT, 0 };
        poll(&pfd, 1, 5);
    }
    if (inFlight > 0 && !disconnected.load()) {
        for (int i = 0; i < NUM_URBS; ++i) {
            if (slots[i].inFlight) ioctl(usbFd, USBDEVFS_DISCARDURB, slots[i].urb);
        }
        for (int t = 0; t < 250 && inFlight > 0; ++t) {
            int err = reapCompletedUrbs(usbFd, slots, inFlight, urbErrors);
            if (err == ENODEV || err == ESHUTDOWN || err == EBADF) {
                disconnected.store(true);
                break;
            }
            if (inFlight > 0) usleep(2000);
        }
    }

    std::string decFinal, usbFinal;
    {
        std::lock_guard<std::mutex> lk(hashMu);
        decHasher.fullHex = decHasher.full.finalHex();
        usbHasher.fullHex = usbHasher.full.finalHex();
        decFinal = decHasher.fullHex;
        usbFinal = usbHasher.fullHex;
    }
    LOGI("Pump finished: frames=%llu urbs=%llu errs=%llu underruns=%llu decBytes=%llu usbBytes=%llu lowBits=%llu disconnected=%s match=%s",
         (unsigned long long)framesSubmitted.load(),
         (unsigned long long)urbsSubmitted.load(),
         (unsigned long long)urbErrors.load(),
         (unsigned long long)underruns.load(),
         (unsigned long long)decHasher.bytes.load(),
         (unsigned long long)usbHasher.bytes.load(),
         (unsigned long long)nonZeroLowBits.load(),
         disconnected.load() ? "true" : "false",
         (decFinal == usbFinal && usbHasher.bytes.load() > 0) ? "true" : "false");

    if (inFlight == 0 || disconnected.load()) {
        for (int i = 0; i < NUM_URBS; ++i) {
            free(slots[i].urb);
            free(slots[i].buf);
        }
    } else {
        LOGE("URB drain incomplete (%d still in flight); leaking slot buffers to prevent UAF", inFlight);
    }

    if (abnormalExit) stopReq.store(true);
    running.store(false);
    cv.notify_all();
}

void UsbEngine::stopAllLocked() {
    stopReq.store(true);
    paused.store(false);
    pendingSeekFrame.store(-1);
    cv.notify_all();
    if (fileThread.joinable()) fileThread.join();
    if (pumpThread.joinable()) pumpThread.join();
    running.store(false);
    decodingActive.store(false);
    cv.notify_all();
}

void UsbEngine::stopAll() {
    stopReq.store(true);
    cv.notify_all();
    std::lock_guard<std::mutex> lk(lifecycleMu);
    stopAllLocked();
}
