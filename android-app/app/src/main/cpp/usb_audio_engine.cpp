#include <jni.h>
#include <android/log.h>
#include <linux/usbdevice_fs.h>
#include <sys/ioctl.h>
#include <sys/resource.h>
#include <poll.h>
#include <unistd.h>
#include <errno.h>
#include <stdlib.h>
#include <string.h>
#include <math.h>
#include <stdint.h>

#include <algorithm>
#include <atomic>
#include <mutex>
#include <condition_variable>
#include <thread>
#include <vector>
#include <string>

#define DR_FLAC_NO_STDIO
#include "dr_flac.h"
#define DR_WAV_NO_STDIO
#include "dr_wav.h"

#define TAG "NotUappNative"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

#ifndef USBDEVFS_URB_ISO_ASAP
#define USBDEVFS_URB_ISO_ASAP 0x02
#endif
#ifndef USBDEVFS_GET_SPEED
#define USBDEVFS_GET_SPEED _IO('U', 31)
#endif

// Compact SHA-256 implementation for decoder-vs-URB bit-exact verification
struct Sha256 {
    uint32_t state[8];
    uint64_t bitlen;
    uint8_t data[64];
    size_t datalen;

    void init() {
        state[0] = 0x6a09e667U; state[1] = 0xbb67ae85U; state[2] = 0x3c6ef372U; state[3] = 0xa54ff53aU;
        state[4] = 0x510e527fU; state[5] = 0x9b05688cU; state[6] = 0x1f83d9abU; state[7] = 0x5be0cd19U;
        bitlen = 0;
        datalen = 0;
    }

    static inline uint32_t rotr(uint32_t x, int n) { return (x >> n) | (x << (32 - n)); }

    void transform(const uint8_t block[64]) {
        static const uint32_t k[64] = {
            0x428a2f98U,0x71374491U,0xb5c0fbcfU,0xe9b5dba5U,0x3956c25bU,0x59f111f1U,0x923f82a4U,0xab1c5ed5U,
            0xd807aa98U,0x12835b01U,0x243185beU,0x550c7dc3U,0x72be5d74U,0x80deb1feU,0x9bdc06a7U,0xc19bf174U,
            0xe49b69c1U,0xefbe4786U,0x0fc19dc6U,0x240ca1ccU,0x2de92c6fU,0x4a7484aaU,0x5cb0a9dcU,0x76f988daU,
            0x983e5152U,0xa831c66dU,0xb00327c8U,0xbf597fc7U,0xc6e00bf3U,0xd5a79147U,0x06ca6351U,0x14292967U,
            0x27b70a85U,0x2e1b2138U,0x4d2c6dfcU,0x53380d13U,0x650a7354U,0x766a0abbU,0x81c2c92eU,0x92722c85U,
            0xa2bfe8a1U,0xa81a664bU,0xc24b8b70U,0xc76c51a3U,0xd192e819U,0xd6990624U,0xf40e3585U,0x106aa070U,
            0x19a4c116U,0x1e376c08U,0x2748774cU,0x34b0bcb5U,0x391c0cb3U,0x4ed8aa4aU,0x5b9cca4fU,0x682e6ff3U,
            0x748f82eeU,0x78a5636fU,0x84c87814U,0x8cc70208U,0x90befffaU,0xa4506cebU,0xbef9a3f7U,0xc67178f2U
        };
        uint32_t m[64];
        for (int i = 0, j = 0; i < 16; ++i, j += 4)
            m[i] = ((uint32_t)block[j] << 24) | ((uint32_t)block[j+1] << 16) | ((uint32_t)block[j+2] << 8) | block[j+3];
        for (int i = 16; i < 64; ++i) {
            uint32_t s0 = rotr(m[i-15], 7) ^ rotr(m[i-15], 18) ^ (m[i-15] >> 3);
            uint32_t s1 = rotr(m[i-2], 17) ^ rotr(m[i-2], 19) ^ (m[i-2] >> 10);
            m[i] = m[i-16] + s0 + m[i-7] + s1;
        }
        uint32_t a=state[0], b=state[1], c=state[2], d=state[3], e=state[4], f=state[5], g=state[6], h=state[7];
        for (int i = 0; i < 64; ++i) {
            uint32_t S1 = rotr(e, 6) ^ rotr(e, 11) ^ rotr(e, 25);
            uint32_t ch = (e & f) ^ ((~e) & g);
            uint32_t t1 = h + S1 + ch + k[i] + m[i];
            uint32_t S0 = rotr(a, 2) ^ rotr(a, 13) ^ rotr(a, 22);
            uint32_t maj = (a & b) ^ (a & c) ^ (b & c);
            uint32_t t2 = S0 + maj;
            h = g; g = f; f = e; e = d + t1; d = c; c = b; b = a; a = t1 + t2;
        }
        state[0]+=a; state[1]+=b; state[2]+=c; state[3]+=d; state[4]+=e; state[5]+=f; state[6]+=g; state[7]+=h;
    }

    void update(const uint8_t* ptr, size_t len) {
        for (size_t i = 0; i < len; ++i) {
            data[datalen++] = ptr[i];
            if (datalen == 64) {
                transform(data);
                bitlen += 512;
                datalen = 0;
            }
        }
    }

    std::string finalHex() {
        Sha256 copy = *this;
        uint32_t i = (uint32_t)copy.datalen;
        if (copy.datalen < 56) {
            copy.data[i++] = 0x80;
            while (i < 56) copy.data[i++] = 0x00;
        } else {
            copy.data[i++] = 0x80;
            while (i < 64) copy.data[i++] = 0x00;
            copy.transform(copy.data);
            memset(copy.data, 0, 56);
        }
        copy.bitlen += copy.datalen * 8ULL;
        for (int j = 0; j < 8; ++j) copy.data[63 - j] = (uint8_t)(copy.bitlen >> (j * 8));
        copy.transform(copy.data);
        char out[65];
        for (int j = 0; j < 8; ++j) snprintf(out + j * 8, 9, "%08x", copy.state[j]);
        out[64] = '\0';
        return std::string(out);
    }
};

struct FdReader {
    int fd;
    int64_t size;
};

static size_t fdReadCb(void* pUser, void* pBuf, size_t bytesToRead) {
    auto* r = static_cast<FdReader*>(pUser);
    ssize_t n = read(r->fd, pBuf, bytesToRead);
    return (n > 0) ? (size_t)n : 0;
}

static drflac_bool32 flacSeekCb(void* pUser, int offset, drflac_seek_origin origin) {
    auto* r = static_cast<FdReader*>(pUser);
    int whence = (origin == DRFLAC_SEEK_SET) ? SEEK_SET : ((origin == DRFLAC_SEEK_CUR) ? SEEK_CUR : SEEK_END);
    return lseek64(r->fd, offset, whence) >= 0 ? DRFLAC_TRUE : DRFLAC_FALSE;
}

static drflac_bool32 flacTellCb(void* pUser, drflac_int64* pCursor) {
    auto* r = static_cast<FdReader*>(pUser);
    off64_t pos = lseek64(r->fd, 0, SEEK_CUR);
    if (pos < 0) return DRFLAC_FALSE;
    *pCursor = (drflac_int64)pos;
    return DRFLAC_TRUE;
}

static drwav_bool32 wavSeekCb(void* pUser, int offset, drwav_seek_origin origin) {
    auto* r = static_cast<FdReader*>(pUser);
    int whence = (origin == DRWAV_SEEK_SET) ? SEEK_SET : ((origin == DRWAV_SEEK_CUR) ? SEEK_CUR : SEEK_END);
    return lseek64(r->fd, offset, whence) >= 0 ? DRWAV_TRUE : DRWAV_FALSE;
}

static drwav_bool32 wavTellCb(void* pUser, drwav_int64* pCursor) {
    auto* r = static_cast<FdReader*>(pUser);
    off64_t pos = lseek64(r->fd, 0, SEEK_CUR);
    if (pos < 0) return DRWAV_FALSE;
    *pCursor = (drwav_int64)pos;
    return DRWAV_TRUE;
}

static constexpr int NUM_URBS = 16;

struct UsbSlot {
    struct usbdevfs_urb* urb = nullptr;
    uint8_t* buf = nullptr;
    size_t bufCap = 0;
    bool inFlight = false;
};

// 5-band double-precision Direct Form II Transposed biquad PEQ for live USB audio
enum class FilterKind {
    LOW_SHELF,
    PEAKING,
    HIGH_SHELF
};

struct BiquadFilter {
    double b0 = 1.0, b1 = 0.0, b2 = 0.0;
    double a1 = 0.0, a2 = 0.0;
    double z1[2] = {0.0, 0.0};
    double z2[2] = {0.0, 0.0};

    void resetState() {
        z1[0] = z1[1] = 0.0;
        z2[0] = z2[1] = 0.0;
    }

    void configure(FilterKind kind, double sampleRate, double freqHz, double q, double gainDb) {
        if (sampleRate <= 0.0 || fabs(gainDb) < 0.01) {
            b0 = 1.0; b1 = 0.0; b2 = 0.0;
            a1 = 0.0; a2 = 0.0;
            return;
        }
        const double clampedFreq = std::min(freqHz, sampleRate * 0.45);
        const double A = pow(10.0, gainDb / 40.0);
        const double w0 = 2.0 * M_PI * clampedFreq / sampleRate;
        const double cosw = cos(w0);
        const double sinw = sin(w0);
        const double alpha = sinw / (2.0 * std::max(0.1, q));

        double nb0 = 1.0, nb1 = 0.0, nb2 = 0.0;
        double na0 = 1.0, na1 = 0.0, na2 = 0.0;

        switch (kind) {
            case FilterKind::PEAKING:
                nb0 = 1.0 + alpha * A;
                nb1 = -2.0 * cosw;
                nb2 = 1.0 - alpha * A;
                na0 = 1.0 + alpha / A;
                na1 = -2.0 * cosw;
                na2 = 1.0 - alpha / A;
                break;
            case FilterKind::LOW_SHELF: {
                const double twoSqrtAAlpha = 2.0 * sqrt(A) * alpha;
                nb0 = A * ((A + 1.0) - (A - 1.0) * cosw + twoSqrtAAlpha);
                nb1 = 2.0 * A * ((A - 1.0) - (A + 1.0) * cosw);
                nb2 = A * ((A + 1.0) - (A - 1.0) * cosw - twoSqrtAAlpha);
                na0 = (A + 1.0) + (A - 1.0) * cosw + twoSqrtAAlpha;
                na1 = -2.0 * ((A - 1.0) + (A + 1.0) * cosw);
                na2 = (A + 1.0) + (A - 1.0) * cosw - twoSqrtAAlpha;
                break;
            }
            case FilterKind::HIGH_SHELF: {
                const double twoSqrtAAlpha = 2.0 * sqrt(A) * alpha;
                nb0 = A * ((A + 1.0) + (A - 1.0) * cosw + twoSqrtAAlpha);
                nb1 = -2.0 * A * ((A - 1.0) + (A + 1.0) * cosw);
                nb2 = A * ((A + 1.0) + (A - 1.0) * cosw - twoSqrtAAlpha);
                na0 = (A + 1.0) - (A - 1.0) * cosw + twoSqrtAAlpha;
                na1 = 2.0 * ((A - 1.0) - (A + 1.0) * cosw);
                na2 = (A + 1.0) - (A - 1.0) * cosw - twoSqrtAAlpha;
                break;
            }
        }
        if (fabs(na0) < 1e-12) na0 = 1.0;
        b0 = nb0 / na0;
        b1 = nb1 / na0;
        b2 = nb2 / na0;
        a1 = na1 / na0;
        a2 = na2 / na0;
    }

    inline double process(double x, int ch) {
        const double y = b0 * x + z1[ch];
        z1[ch] = b1 * x - a1 * y + z2[ch];
        z2[ch] = b2 * x - a2 * y;
        return y;
    }
};

struct PeqChain {
    static constexpr int NUM_BANDS = 5;
    BiquadFilter bands[NUM_BANDS];
    double preAmpLinear = 1.0;

    void resetState() {
        for (int i = 0; i < NUM_BANDS; ++i) bands[i].resetState();
    }

    void configure(int sampleRate, const float gainsDb[NUM_BANDS]) {
        static constexpr double FREQS[NUM_BANDS] = {60.0, 230.0, 1000.0, 3600.0, 14000.0};
        static constexpr double QS[NUM_BANDS] = {0.70710678, 1.0, 1.0, 1.0, 0.70710678};
        static constexpr FilterKind KINDS[NUM_BANDS] = {
            FilterKind::LOW_SHELF,
            FilterKind::PEAKING,
            FilterKind::PEAKING,
            FilterKind::PEAKING,
            FilterKind::HIGH_SHELF
        };
        double maxPos = 0.0;
        for (int i = 0; i < NUM_BANDS; ++i) {
            const double g = std::max(-6.0, std::min(6.0, (double)gainsDb[i]));
            if (g > maxPos) maxPos = g;
            bands[i].configure(KINDS[i], (double)sampleRate, FREQS[i], QS[i], g);
        }
        if (maxPos > 0.01) {
            const double preAmpDb = -(maxPos + 0.5);
            preAmpLinear = pow(10.0, preAmpDb / 20.0);
        } else {
            preAmpLinear = 1.0;
        }
    }

    void processBufferInPlace(uint8_t* buf, size_t totalBytes, int channels, int subslotBytes) {
        if (channels != 2 || (subslotBytes != 2 && subslotBytes != 3 && subslotBytes != 4)) return;
        const size_t frameBytes = (size_t)channels * (size_t)subslotBytes;
        const size_t frames = totalBytes / frameBytes;
        uint8_t* p = buf;
        for (size_t f = 0; f < frames; ++f) {
            for (int ch = 0; ch < 2; ++ch) {
                double x = 0.0;
                if (subslotBytes == 2) {
                    const int16_t s = (int16_t)((uint16_t)p[0] | ((uint16_t)p[1] << 8));
                    x = (double)s / 32768.0;
                } else if (subslotBytes == 3) {
                    int32_t raw = (int32_t)((uint32_t)p[0] | ((uint32_t)p[1] << 8) | ((uint32_t)p[2] << 16));
                    if (raw & 0x800000) raw |= ~0xFFFFFF;
                    x = (double)raw / 8388608.0;
                } else {
                    const int32_t raw = (int32_t)((uint32_t)p[0] | ((uint32_t)p[1] << 8) | ((uint32_t)p[2] << 16) | ((uint32_t)p[3] << 24));
                    x = (double)raw / 2147483648.0;
                }

                double y = x * preAmpLinear;
                for (int b = 0; b < NUM_BANDS; ++b) {
                    y = bands[b].process(y, ch);
                }
                if (y > 1.0) y = 1.0;
                if (y < -1.0) y = -1.0;

                if (subslotBytes == 2) {
                    int32_t v = (int32_t)llround(y * 32767.0);
                    if (v < -32768) v = -32768;
                    if (v > 32767) v = 32767;
                    const uint16_t u = (uint16_t)(int16_t)v;
                    p[0] = u & 0xFF;
                    p[1] = (u >> 8) & 0xFF;
                    p += 2;
                } else if (subslotBytes == 3) {
                    int32_t v = (int32_t)llround(y * 8388607.0);
                    if (v < -8388608) v = -8388608;
                    if (v > 8388607) v = 8388607;
                    const uint32_t u = (uint32_t)v;
                    p[0] = u & 0xFF;
                    p[1] = (u >> 8) & 0xFF;
                    p[2] = (u >> 16) & 0xFF;
                    p += 3;
                } else {
                    int64_t v = llround(y * 2147483647.0);
                    if (v < -2147483648LL) v = -2147483648LL;
                    if (v > 2147483647LL) v = 2147483647LL;
                    const uint32_t u = (uint32_t)(int32_t)v;
                    p[0] = u & 0xFF;
                    p[1] = (u >> 8) & 0xFF;
                    p[2] = (u >> 16) & 0xFF;
                    p[3] = (u >> 24) & 0xFF;
                    p += 4;
                }
            }
        }
    }
};

struct UsbEngine {
    std::mutex mu;
    std::condition_variable cv;

    int usbFd = -1;
    int endpoint = 0x07;
    int sampleRate = 48000;
    int channels = 2;
    int subslotBytes = 2;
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
    std::atomic<uint64_t> decoderHashedBytes{0};
    std::atomic<uint64_t> usbHashedBytes{0};
    std::atomic<uint64_t> nonZeroLowBits{0};

    std::mutex hashMu;
    Sha256 shaDecoder;
    Sha256 shaUsb;
    std::string lastDecHash;
    std::string lastUsbHash;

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

    void setPeq(bool enabled, const float gains[PeqChain::NUM_BANDS]) {
        std::lock_guard<std::mutex> lk(peqMu);
        bool wasEnabled = peqEnabled.load(std::memory_order_relaxed);
        for (int i = 0; i < PeqChain::NUM_BANDS; ++i) {
            float g = gains[i];
            if (g < -6.0f) g = -6.0f;
            if (g > 6.0f) g = 6.0f;
            peqGainsDb[i] = g;
        }
        if (enabled && !wasEnabled) {
            peqResetPending.store(true, std::memory_order_release);
        }
        peqEnabled.store(enabled, std::memory_order_release);
        peqGeneration.fetch_add(1, std::memory_order_release);
    }

    void initRing(size_t bytes) {
        std::lock_guard<std::mutex> lk(mu);
        ring.assign(bytes, 0);
        ringCap = bytes;
        ringRead = 0;
        ringWrite = 0;
        ringAvail = 0;
    }

    void clearRing() {
        std::lock_guard<std::mutex> lk(mu);
        ringRead = 0;
        ringWrite = 0;
        ringAvail = 0;
        cv.notify_all();
    }

    size_t pushRing(const uint8_t* data, size_t len) {
        size_t offset = 0;
        while (offset < len && !stopReq.load() && pendingSeekFrame.load() < 0) {
            std::unique_lock<std::mutex> lk(mu);
            cv.wait(lk, [&] { return (ringCap - ringAvail) > 0 || stopReq.load() || pendingSeekFrame.load() >= 0; });
            if (stopReq.load() || pendingSeekFrame.load() >= 0) break;
            size_t freeSpace = ringCap - ringAvail;
            size_t chunk = std::min(len - offset, freeSpace);
            size_t first = std::min(chunk, ringCap - ringWrite);
            memcpy(&ring[ringWrite], data + offset, first);
            if (chunk > first) memcpy(&ring[0], data + offset + first, chunk - first);
            ringWrite = (ringWrite + chunk) % ringCap;
            ringAvail += chunk;
            offset += chunk;
            cv.notify_all();
        }
        return offset;
    }

    size_t popRingExact(uint8_t* dst, size_t len) {
        std::lock_guard<std::mutex> lk(mu);
        if (ringAvail < len) return 0;
        size_t first = std::min(len, ringCap - ringRead);
        memcpy(dst, &ring[ringRead], first);
        if (len > first) memcpy(dst + first, &ring[0], len - first);
        ringRead = (ringRead + len) % ringCap;
        ringAvail -= len;
        cv.notify_all();
        return len;
    }

    void resetHashes(uint64_t limitBytes) {
        std::lock_guard<std::mutex> lk(hashMu);
        shaDecoder.init();
        shaUsb.init();
        decoderHashedBytes.store(0);
        usbHashedBytes.store(0);
        nonZeroLowBits.store(0);
        hashLimitBytes.store(limitBytes);
        lastDecHash.clear();
        lastUsbHash.clear();
    }

    void hashDecoderBytes(const uint8_t* ptr, size_t len) {
        std::lock_guard<std::mutex> lk(hashMu);
        uint64_t cur = decoderHashedBytes.load();
        uint64_t lim = hashLimitBytes.load();
        if (cur >= lim) return;
        size_t take = (size_t)std::min<uint64_t>(len, lim - cur);
        shaDecoder.update(ptr, take);
        decoderHashedBytes.store(cur + take);
    }

    void hashUsbBytes(const uint8_t* ptr, size_t len) {
        std::lock_guard<std::mutex> lk(hashMu);
        uint64_t cur = usbHashedBytes.load();
        uint64_t lim = hashLimitBytes.load();
        if (cur >= lim) return;
        size_t take = (size_t)std::min<uint64_t>(len, lim - cur);
        shaUsb.update(ptr, take);
        usbHashedBytes.store(cur + take);
    }

    void pumpLoop(int silenceLeadUrbs, uint64_t stopAfterFrames, bool allowPeq) {
        setpriority(PRIO_PROCESS, 0, -16);
        const int frameBytes = channels * subslotBytes;
        const size_t maxSlotBytes = (size_t)packetsPerUrb * (size_t)maxPacketSize;
        std::vector<UsbSlot> slots(NUM_URBS);
        for (int i = 0; i < NUM_URBS; ++i) {
            slots[i].urb = (struct usbdevfs_urb*)calloc(1, sizeof(struct usbdevfs_urb) + packetsPerUrb * sizeof(struct usbdevfs_iso_packet_desc));
            slots[i].bufCap = maxSlotBytes;
            slots[i].buf = (uint8_t*)calloc(1, maxSlotBytes);
        }

        PeqChain localPeq;
        uint64_t seenPeqGen = UINT64_MAX;
        localPeq.resetState();

        uint32_t acc = 0;
        uint64_t localFrames = 0;
        int inFlight = 0;
        bool startAudioCounted = false;

        auto fillAndSubmit = [&](UsbSlot& slot, bool forceSilence) -> bool {
            uint32_t totalBytes = 0;
            uint32_t pktFramesSum = 0;
            for (int p = 0; p < packetsPerUrb; ++p) {
                acc += (uint32_t)sampleRate;
                uint32_t f = acc / (uint32_t)packetsPerSec;
                acc %= (uint32_t)packetsPerSec;
                uint32_t b = f * (uint32_t)frameBytes;
                if (b > (uint32_t)maxPacketSize) b = (uint32_t)maxPacketSize;
                slot.urb->iso_frame_desc[p].length = b;
                slot.urb->iso_frame_desc[p].actual_length = 0;
                slot.urb->iso_frame_desc[p].status = 0;
                totalBytes += b;
                pktFramesSum += f;
            }

            const bool emitSilence = forceSilence || paused.load();
            bool consumedAudio = false;
            if (emitSilence) {
                memset(slot.buf, 0, totalBytes);
            } else {
                size_t got = popRingExact(slot.buf, totalBytes);
                if (got == 0) {
                    memset(slot.buf, 0, totalBytes);
                    if (!eofFlag.load() && startAudioCounted) {
                        underruns.fetch_add(1);
                    }
                } else {
                    startAudioCounted = true;
                    consumedAudio = true;
                    if (allowPeq && peqEnabled.load(std::memory_order_acquire)) {
                        const uint64_t gen = peqGeneration.load(std::memory_order_acquire);
                        if (gen != seenPeqGen) {
                            float localGains[PeqChain::NUM_BANDS];
                            {
                                std::lock_guard<std::mutex> lk(peqMu);
                                memcpy(localGains, peqGainsDb, sizeof(localGains));
                            }
                            localPeq.configure(sampleRate, localGains);
                            seenPeqGen = gen;
                        }
                        if (peqResetPending.exchange(false, std::memory_order_acq_rel)) {
                            localPeq.resetState();
                        }
                        localPeq.processBufferInPlace(slot.buf, totalBytes, channels, subslotBytes);
                    }
                    hashUsbBytes(slot.buf, totalBytes);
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
                LOGE("USBDEVFS_SUBMITURB failed: errno=%d (%s)", errno, strerror(errno));
                urbErrors.fetch_add(1);
                return false;
            }
            slot.inFlight = true;
            inFlight++;
            urbsSubmitted.fetch_add(1);
            if (!emitSilence) {
                localFrames += pktFramesSum;
                framesSubmitted.store(localFrames);
                if (consumedAudio) {
                    framesPlayedSinceBase.fetch_add(pktFramesSum);
                }
            }
            return true;
        };

        // Pre-fill pipeline with silence URBs (Bug 4 fix from decent-player)
        for (int i = 0; i < NUM_URBS; ++i) {
            if (!fillAndSubmit(slots[i], i < silenceLeadUrbs)) break;
        }

        while (!stopReq.load() && inFlight > 0) {
            if (stopAfterFrames > 0 && localFrames >= stopAfterFrames) break;
            if (eofFlag.load() && !paused.load()) {
                std::lock_guard<std::mutex> lk(mu);
                if (ringAvail < (size_t)frameBytes * 64) break;
            }

            struct pollfd pfd = { usbFd, POLLOUT, 0 };
            int pr = poll(&pfd, 1, 15);
            if (pr < 0 && errno == EINTR) continue;
            if (pr < 0) {
                urbErrors.fetch_add(1);
                break;
            }

            struct usbdevfs_urb* reaped = nullptr;
            while (ioctl(usbFd, USBDEVFS_REAPURBNDELAY, &reaped) == 0 && reaped != nullptr) {
                auto* slot = static_cast<UsbSlot*>(reaped->usercontext);
                if (reaped->status != 0 || reaped->error_count > 0) {
                    urbErrors.fetch_add(1);
                }
                slot->inFlight = false;
                inFlight--;

                if (!stopReq.load() && (stopAfterFrames == 0 || localFrames < stopAfterFrames)) {
                    if (!fillAndSubmit(*slot, false)) {
                        stopReq.store(true);
                        break;
                    }
                }
            }
            if (errno != EAGAIN && errno != 0 && !stopReq.load() && pr > 0) {
                if (errno == ENODEV || errno == ESHUTDOWN) {
                    LOGE("USB device disconnected during reap: errno=%d", errno);
                    stopReq.store(true);
                }
            }
        }

        // Fast clean drain of all remaining URBs BEFORE returning so setAlt(0) never runs with pending URBs
        for (int pass = 0; pass < 40 && inFlight > 0; ++pass) {
            struct usbdevfs_urb* reaped = nullptr;
            while (ioctl(usbFd, USBDEVFS_REAPURBNDELAY, &reaped) == 0 && reaped != nullptr) {
                auto* slot = static_cast<UsbSlot*>(reaped->usercontext);
                slot->inFlight = false;
                inFlight--;
            }
            if (inFlight <= 0) break;
            struct pollfd pfd = { usbFd, POLLOUT, 0 };
            poll(&pfd, 1, 5);
        }
        if (inFlight > 0) {
            for (int i = 0; i < NUM_URBS; ++i) {
                if (slots[i].inFlight) ioctl(usbFd, USBDEVFS_DISCARDURB, slots[i].urb);
            }
            struct usbdevfs_urb* reaped = nullptr;
            for (int t = 0; t < 25 && inFlight > 0; ++t) {
                while (ioctl(usbFd, USBDEVFS_REAPURBNDELAY, &reaped) == 0 && reaped != nullptr) {
                    inFlight--;
                }
                usleep(2000);
            }
        }

        std::string decFinal, usbFinal;
        {
            std::lock_guard<std::mutex> lk(hashMu);
            lastDecHash = shaDecoder.finalHex();
            lastUsbHash = shaUsb.finalHex();
            decFinal = lastDecHash;
            usbFinal = lastUsbHash;
        }
        LOGI("Pump finished: frames=%llu urbs=%llu errs=%llu underruns=%llu decBytes=%llu usbBytes=%llu lowBits=%llu match=%s",
             (unsigned long long)framesSubmitted.load(),
             (unsigned long long)urbsSubmitted.load(),
             (unsigned long long)urbErrors.load(),
             (unsigned long long)underruns.load(),
             (unsigned long long)decoderHashedBytes.load(),
             (unsigned long long)usbHashedBytes.load(),
             (unsigned long long)nonZeroLowBits.load(),
             (decFinal == usbFinal && usbHashedBytes.load() > 0) ? "true" : "false");

        for (int i = 0; i < NUM_URBS; ++i) {
            free(slots[i].urb);
            free(slots[i].buf);
        }
        running.store(false);
    }

    void stopAll() {
        stopReq.store(true);
        paused.store(false);
        pendingSeekFrame.store(-1);
        cv.notify_all();
        if (fileThread.joinable()) fileThread.join();
        if (pumpThread.joinable()) pumpThread.join();
        running.store(false);
        decodingActive.store(false);
    }
};

static UsbEngine gEngine;

static void packS16(const int16_t* in, size_t samples, int usbSubslotBytes, std::vector<uint8_t>& out) {
    out.resize(samples * usbSubslotBytes);
    uint8_t* p = out.data();
    for (size_t i = 0; i < samples; ++i) {
        uint16_t u = (uint16_t)in[i];
        if (usbSubslotBytes == 2) {
            p[0] = u & 0xFF; p[1] = (u >> 8) & 0xFF; p += 2;
        } else if (usbSubslotBytes == 3) {
            p[0] = 0; p[1] = u & 0xFF; p[2] = (u >> 8) & 0xFF; p += 3;
        } else {
            p[0] = 0; p[1] = 0; p[2] = u & 0xFF; p[3] = (u >> 8) & 0xFF; p += 4;
        }
    }
}

static void packS32(const int32_t* in, size_t samples, int srcBits, int usbSubslotBytes, std::vector<uint8_t>& out, uint64_t* outLowBits = nullptr) {
    out.resize(samples * usbSubslotBytes);
    uint8_t* p = out.data();
    uint64_t lowCount = 0;
    for (size_t i = 0; i < samples; ++i) {
        uint32_t u = (uint32_t)in[i];
        uint32_t s24 = u >> 8;
        if (srcBits >= 24 && (s24 & 0xFF) != 0) {
            lowCount++;
        }
        if (usbSubslotBytes == 3) {
            p[0] = s24 & 0xFF; p[1] = (s24 >> 8) & 0xFF; p[2] = (s24 >> 16) & 0xFF; p += 3;
        } else if (usbSubslotBytes == 4) {
            p[0] = u & 0xFF; p[1] = (u >> 8) & 0xFF; p[2] = (u >> 16) & 0xFF; p[3] = (u >> 24) & 0xFF; p += 4;
        } else {
            uint32_t s16 = u >> 16;
            p[0] = s16 & 0xFF; p[1] = (s16 >> 8) & 0xFF; p += 2;
        }
    }
    if (outLowBits) *outLowBits += lowCount;
}

extern "C" {

JNIEXPORT jint JNICALL
Java_com_notuapp_audio_NativeUsbEngine_nativeGetUsbSpeed(JNIEnv*, jobject, jint fd) {
    int speed = 3; // fallback HIGH
    if (ioctl(fd, USBDEVFS_GET_SPEED, &speed) < 0) {
        return -errno;
    }
    return speed;
}

JNIEXPORT jint JNICALL
Java_com_notuapp_audio_NativeUsbEngine_nativeConnectKernelDriver(JNIEnv*, jobject, jint fd, jint ifno) {
    struct usbdevfs_ioctl cmd{};
    cmd.ifno = ifno;
    cmd.ioctl_code = USBDEVFS_CONNECT;
    cmd.data = nullptr;
    if (ioctl(fd, USBDEVFS_IOCTL, &cmd) < 0) {
        return -errno;
    }
    return 0;
}

JNIEXPORT void JNICALL
Java_com_notuapp_audio_NativeUsbEngine_nativeStop(JNIEnv*, jobject) {
    gEngine.stopAll();
}

JNIEXPORT jstring JNICALL
Java_com_notuapp_audio_NativeUsbEngine_nativeRunSineProbe(
    JNIEnv* env, jobject, jint fd, jint endpoint, jint sampleRate, jint subslotBytes,
    jint maxPacketSize, jint packetsPerSec, jint durationMs
) {
    gEngine.stopAll();
    gEngine.usbFd = fd;
    gEngine.endpoint = endpoint;
    gEngine.sampleRate = sampleRate;
    gEngine.channels = 2;
    gEngine.subslotBytes = subslotBytes;
    gEngine.maxPacketSize = maxPacketSize;
    gEngine.packetsPerSec = packetsPerSec;
    gEngine.packetsPerUrb = (packetsPerSec >= 8000) ? 32 : 8;
    gEngine.urbsSubmitted.store(0);
    gEngine.urbErrors.store(0);
    gEngine.underruns.store(0);
    gEngine.framesSubmitted.store(0);
    gEngine.playbackBaseFrame.store(0);
    gEngine.framesPlayedSinceBase.store(0);
    gEngine.totalSrcFrames.store(0);
    gEngine.stopReq.store(false);
    gEngine.paused.store(false);
    gEngine.pendingSeekFrame.store(-1);
    gEngine.eofFlag.store(false);

    uint64_t totalFrames = (uint64_t)sampleRate * (uint64_t)durationMs / 1000ULL;
    uint64_t hashBytes = std::min<uint64_t>(totalFrames, (uint64_t)sampleRate * 30ULL) * 2ULL * (uint64_t)subslotBytes;
    gEngine.resetHashes(hashBytes);
    gEngine.initRing(512 * 1024);

    // Pre-generate -20 dBFS 1 kHz sine in exact target integer format
    const double twoPiFreq = 2.0 * M_PI * 1000.0 / (double)sampleRate;
    gEngine.running.store(true);
    gEngine.pumpThread = std::thread([totalFrames] {
        gEngine.pumpLoop(4, totalFrames, false);
    });

    std::vector<uint8_t> chunk(4096 * 2 * subslotBytes);
    uint64_t genFrames = 0;
    while (genFrames < totalFrames + 4096 && !gEngine.stopReq.load()) {
        size_t batch = 1024;
        uint8_t* p = chunk.data();
        for (size_t i = 0; i < batch; ++i) {
            double v = sin(twoPiFreq * (double)(genFrames + i)) * 0.1;
            int32_t s32 = (int32_t)llround(v * 2147483647.0);
            int16_t s16 = (int16_t)llround(v * 32767.0);
            for (int ch = 0; ch < 2; ++ch) {
                if (subslotBytes == 2) {
                    uint16_t u = (uint16_t)s16;
                    p[0] = u & 0xFF; p[1] = (u >> 8) & 0xFF; p += 2;
                } else if (subslotBytes == 3) {
                    uint32_t s24 = ((uint32_t)s32) >> 8;
                    p[0] = s24 & 0xFF; p[1] = (s24 >> 8) & 0xFF; p[2] = (s24 >> 16) & 0xFF; p += 3;
                } else {
                    uint32_t u = (uint32_t)s32;
                    p[0] = u & 0xFF; p[1] = (u >> 8) & 0xFF; p[2] = (u >> 16) & 0xFF; p[3] = (u >> 24) & 0xFF; p += 4;
                }
            }
        }
        size_t bytes = batch * 2 * (size_t)subslotBytes;
        gEngine.hashDecoderBytes(chunk.data(), bytes);
        gEngine.pushRing(chunk.data(), bytes);
        genFrames += batch;
    }
    gEngine.eofFlag.store(true);
    if (gEngine.pumpThread.joinable()) gEngine.pumpThread.join();

    char summary[512];
    snprintf(summary, sizeof(summary),
             "rate=%d bits=%d frames=%llu urbs=%llu errs=%llu underruns=%llu shaMatch=%s dec=%s usb=%s",
             sampleRate, subslotBytes * 8,
             (unsigned long long)gEngine.framesSubmitted.load(),
             (unsigned long long)gEngine.urbsSubmitted.load(),
             (unsigned long long)gEngine.urbErrors.load(),
             (unsigned long long)gEngine.underruns.load(),
             (gEngine.lastDecHash == gEngine.lastUsbHash && !gEngine.lastUsbHash.empty()) ? "true" : "false",
             gEngine.lastDecHash.c_str(), gEngine.lastUsbHash.c_str());
    return env->NewStringUTF(summary);
}

JNIEXPORT jintArray JNICALL
Java_com_notuapp_audio_NativeUsbEngine_nativeProbeAudioFile(JNIEnv* env, jobject, jint fileFd, jboolean isWav) {
    lseek64(fileFd, 0, SEEK_SET);
    FdReader reader{fileFd, 0};
    int rate = 0, ch = 0, bits = 0;
    if (isWav) {
        drwav wav;
        if (drwav_init(&wav, fdReadCb, wavSeekCb, wavTellCb, &reader, nullptr)) {
            rate = (int)wav.sampleRate;
            ch = (int)wav.channels;
            bits = (int)wav.bitsPerSample;
            drwav_uninit(&wav);
        }
    } else {
        drflac* flac = drflac_open(fdReadCb, flacSeekCb, flacTellCb, &reader, nullptr);
        if (flac) {
            rate = (int)flac->sampleRate;
            ch = (int)flac->channels;
            bits = (int)flac->bitsPerSample;
            drflac_close(flac);
        }
    }
    jint arr[3] = {rate, ch, bits};
    jintArray out = env->NewIntArray(3);
    env->SetIntArrayRegion(out, 0, 3, arr);
    return out;
}

JNIEXPORT jboolean JNICALL
Java_com_notuapp_audio_NativeUsbEngine_nativeStartFilePlayback(
    JNIEnv*, jobject, jint fileFd, jboolean isWav,
    jint usbFd, jint endpoint, jint sampleRate, jint srcBits,
    jint usbSubslotBytes, jint maxPacketSize, jint packetsPerSec
) {
    gEngine.stopAll();
    int dupFd = dup(fileFd);
    if (dupFd < 0) return JNI_FALSE;
    lseek64(dupFd, 0, SEEK_SET);

    gEngine.usbFd = usbFd;
    gEngine.endpoint = endpoint;
    gEngine.sampleRate = sampleRate;
    gEngine.channels = 2;
    gEngine.subslotBytes = usbSubslotBytes;
    gEngine.maxPacketSize = maxPacketSize;
    gEngine.packetsPerSec = packetsPerSec;
    gEngine.packetsPerUrb = (packetsPerSec >= 8000) ? 32 : 8;
    gEngine.urbsSubmitted.store(0);
    gEngine.urbErrors.store(0);
    gEngine.underruns.store(0);
    gEngine.framesSubmitted.store(0);
    gEngine.playbackBaseFrame.store(0);
    gEngine.framesPlayedSinceBase.store(0);
    gEngine.decodedFrames.store(0);
    gEngine.totalSrcFrames.store(0);
    gEngine.srcBitsPerSample.store(srcBits);
    gEngine.stopReq.store(false);
    gEngine.paused.store(false);
    gEngine.pendingSeekFrame.store(-1);
    gEngine.eofFlag.store(false);

    uint64_t hashLimit = (uint64_t)sampleRate * 30ULL * 2ULL * (uint64_t)usbSubslotBytes;
    gEngine.resetHashes(hashLimit);
    gEngine.initRing(512 * 1024);

    gEngine.running.store(true);
    gEngine.decodingActive.store(true);
    gEngine.peqResetPending.store(true);
    gEngine.pumpThread = std::thread([] { gEngine.pumpLoop(8, 0, true); });

    gEngine.fileThread = std::thread([dupFd, isWav, srcBits, usbSubslotBytes] {
        FdReader reader{dupFd, 0};
        std::vector<int16_t> s16Buf(2048 * 2);
        std::vector<int32_t> s32Buf(2048 * 2);
        std::vector<uint8_t> packed;

        if (isWav) {
            drwav wav;
            if (drwav_init(&wav, fdReadCb, wavSeekCb, wavTellCb, &reader, nullptr)) {
                gEngine.totalSrcFrames.store(wav.totalPCMFrameCount);
                while (!gEngine.stopReq.load()) {
                    int64_t seekTo = gEngine.pendingSeekFrame.exchange(-1);
                    if (seekTo >= 0) {
                        uint64_t clamped = (uint64_t)std::min<int64_t>(seekTo, (int64_t)wav.totalPCMFrameCount);
                        if (drwav_seek_to_pcm_frame(&wav, clamped)) {
                            gEngine.clearRing();
                            gEngine.peqResetPending.store(true);
                            gEngine.playbackBaseFrame.store(clamped);
                            gEngine.framesPlayedSinceBase.store(0);
                            gEngine.decodedFrames.store(clamped);
                        }
                    }
                    if (srcBits == 16) {
                        drwav_uint64 n = drwav_read_pcm_frames_s16(&wav, 2048, s16Buf.data());
                        if (n == 0) break;
                        size_t samples = (size_t)n * wav.channels;
                        if (usbSubslotBytes == 2 && wav.channels == 2) {
                            const uint8_t* raw = reinterpret_cast<const uint8_t*>(s16Buf.data());
                            size_t bytes = samples * 2;
                            gEngine.hashDecoderBytes(raw, bytes);
                            gEngine.pushRing(raw, bytes);
                        } else {
                            packS16(s16Buf.data(), samples, usbSubslotBytes, packed);
                            gEngine.hashDecoderBytes(packed.data(), packed.size());
                            gEngine.pushRing(packed.data(), packed.size());
                        }
                        gEngine.decodedFrames.fetch_add(n);
                    } else {
                        drwav_uint64 n = drwav_read_pcm_frames_s32(&wav, 2048, s32Buf.data());
                        if (n == 0) break;
                        uint64_t low = 0;
                        packS32(s32Buf.data(), (size_t)n * wav.channels, srcBits, usbSubslotBytes, packed, &low);
                        if (low) gEngine.nonZeroLowBits.fetch_add(low);
                        gEngine.hashDecoderBytes(packed.data(), packed.size());
                        gEngine.pushRing(packed.data(), packed.size());
                        gEngine.decodedFrames.fetch_add(n);
                    }
                }
                drwav_uninit(&wav);
            }
        } else {
            drflac* flac = drflac_open(fdReadCb, flacSeekCb, flacTellCb, &reader, nullptr);
            if (flac) {
                gEngine.totalSrcFrames.store(flac->totalPCMFrameCount);
                while (!gEngine.stopReq.load()) {
                    int64_t seekTo = gEngine.pendingSeekFrame.exchange(-1);
                    if (seekTo >= 0) {
                        uint64_t clamped = (uint64_t)std::min<int64_t>(seekTo, (int64_t)flac->totalPCMFrameCount);
                        if (drflac_seek_to_pcm_frame(flac, clamped)) {
                            gEngine.clearRing();
                            gEngine.peqResetPending.store(true);
                            gEngine.playbackBaseFrame.store(clamped);
                            gEngine.framesPlayedSinceBase.store(0);
                            gEngine.decodedFrames.store(clamped);
                        }
                    }
                    if (srcBits == 16) {
                        drflac_uint64 n = drflac_read_pcm_frames_s16(flac, 2048, s16Buf.data());
                        if (n == 0) break;
                        size_t samples = (size_t)n * flac->channels;
                        if (usbSubslotBytes == 2 && flac->channels == 2) {
                            const uint8_t* raw = reinterpret_cast<const uint8_t*>(s16Buf.data());
                            size_t bytes = samples * 2;
                            gEngine.hashDecoderBytes(raw, bytes);
                            gEngine.pushRing(raw, bytes);
                        } else {
                            packS16(s16Buf.data(), samples, usbSubslotBytes, packed);
                            gEngine.hashDecoderBytes(packed.data(), packed.size());
                            gEngine.pushRing(packed.data(), packed.size());
                        }
                        gEngine.decodedFrames.fetch_add(n);
                    } else {
                        drflac_uint64 n = drflac_read_pcm_frames_s32(flac, 2048, s32Buf.data());
                        if (n == 0) break;
                        uint64_t low = 0;
                        packS32(s32Buf.data(), (size_t)n * flac->channels, srcBits, usbSubslotBytes, packed, &low);
                        if (low) gEngine.nonZeroLowBits.fetch_add(low);
                        gEngine.hashDecoderBytes(packed.data(), packed.size());
                        gEngine.pushRing(packed.data(), packed.size());
                        gEngine.decodedFrames.fetch_add(n);
                    }
                }
                drflac_close(flac);
            }
        }
        close(dupFd);
        gEngine.eofFlag.store(true);
        gEngine.decodingActive.store(false);
    });
    return JNI_TRUE;
}

// Step 4 hook: streaming raw PCM frames (e.g. decoded MediaCodec Opus/AAC for YouTube) directly into usbfs ring
JNIEXPORT jboolean JNICALL
Java_com_notuapp_audio_NativeUsbEngine_nativeStartPcmStream(
    JNIEnv*, jobject, jint usbFd, jint endpoint, jint sampleRate, jint usbSubslotBytes,
    jint maxPacketSize, jint packetsPerSec
) {
    gEngine.stopAll();
    gEngine.usbFd = usbFd;
    gEngine.endpoint = endpoint;
    gEngine.sampleRate = sampleRate;
    gEngine.channels = 2;
    gEngine.subslotBytes = usbSubslotBytes;
    gEngine.maxPacketSize = maxPacketSize;
    gEngine.packetsPerSec = packetsPerSec;
    gEngine.packetsPerUrb = (packetsPerSec >= 8000) ? 32 : 8;
    gEngine.urbsSubmitted.store(0);
    gEngine.urbErrors.store(0);
    gEngine.underruns.store(0);
    gEngine.framesSubmitted.store(0);
    gEngine.playbackBaseFrame.store(0);
    gEngine.framesPlayedSinceBase.store(0);
    gEngine.totalSrcFrames.store(0);
    gEngine.stopReq.store(false);
    gEngine.paused.store(false);
    gEngine.pendingSeekFrame.store(-1);
    gEngine.eofFlag.store(false);

    uint64_t hashLimit = (uint64_t)sampleRate * 30ULL * 2ULL * (uint64_t)usbSubslotBytes;
    gEngine.resetHashes(hashLimit);
    gEngine.initRing(512 * 1024);

    gEngine.running.store(true);
    gEngine.peqResetPending.store(true);
    gEngine.pumpThread = std::thread([] { gEngine.pumpLoop(8, 0, true); });
    return JNI_TRUE;
}

JNIEXPORT jint JNICALL
Java_com_notuapp_audio_NativeUsbEngine_nativeWritePcmBytes(
    JNIEnv* env, jobject, jbyteArray data, jint offset, jint length
) {
    if (!gEngine.running.load() || gEngine.stopReq.load() || length <= 0) return -1;
    std::vector<uint8_t> tmp((size_t)length);
    env->GetByteArrayRegion(data, offset, length, reinterpret_cast<jbyte*>(tmp.data()));
    gEngine.hashDecoderBytes(tmp.data(), (size_t)length);
    size_t written = gEngine.pushRing(tmp.data(), (size_t)length);
    return (jint)written;
}

JNIEXPORT void JNICALL
Java_com_notuapp_audio_NativeUsbEngine_nativeMarkPcmEof(JNIEnv*, jobject) {
    gEngine.eofFlag.store(true);
}

JNIEXPORT void JNICALL
Java_com_notuapp_audio_NativeUsbEngine_nativeSetPaused(JNIEnv*, jobject, jboolean isPaused) {
    gEngine.paused.store(isPaused == JNI_TRUE);
    gEngine.cv.notify_all();
}

JNIEXPORT void JNICALL
Java_com_notuapp_audio_NativeUsbEngine_nativeSeekMs(JNIEnv*, jobject, jlong positionMs) {
    if (!gEngine.running.load() || gEngine.sampleRate <= 0) return;
    int64_t clampedMs = positionMs < 0 ? 0 : (int64_t)positionMs;
    int64_t targetFrame = (clampedMs * (int64_t)gEngine.sampleRate) / 1000LL;
    gEngine.pendingSeekFrame.store(targetFrame);
    gEngine.cv.notify_all();
}

JNIEXPORT jlongArray JNICALL
Java_com_notuapp_audio_NativeUsbEngine_nativeGetPlaybackProgress(JNIEnv* env, jobject) {
    int sr = gEngine.sampleRate > 0 ? gEngine.sampleRate : 48000;
    uint64_t curFrame = gEngine.playbackBaseFrame.load() + gEngine.framesPlayedSinceBase.load();
    uint64_t totFrames = gEngine.totalSrcFrames.load();
    if (totFrames > 0 && curFrame > totFrames) curFrame = totFrames;
    jlong posMs = (jlong)((curFrame * 1000ULL) / (uint64_t)sr);
    jlong durMs = (jlong)((totFrames * 1000ULL) / (uint64_t)sr);
    jlong pausedFlag = gEngine.paused.load() ? 1L : 0L;
    jlong runningFlag = gEngine.running.load() ? 1L : 0L;
    jlong arr[4] = {posMs, durMs, pausedFlag, runningFlag};
    jlongArray out = env->NewLongArray(4);
    env->SetLongArrayRegion(out, 0, 4, arr);
    return out;
}

JNIEXPORT void JNICALL
Java_com_notuapp_audio_NativeUsbEngine_nativeSetPeq(JNIEnv* env, jobject, jboolean enabled, jfloatArray gainsDb) {
    float gains[PeqChain::NUM_BANDS] = {0.0f, 0.0f, 0.0f, 0.0f, 0.0f};
    if (gainsDb != nullptr) {
        jsize n = env->GetArrayLength(gainsDb);
        jint copyCount = n < PeqChain::NUM_BANDS ? n : PeqChain::NUM_BANDS;
        if (copyCount > 0) {
            env->GetFloatArrayRegion(gainsDb, 0, copyCount, gains);
        }
    }
    gEngine.setPeq(enabled == JNI_TRUE, gains);
    LOGI("PEQ updated: enabled=%s gains=[%.1f, %.1f, %.1f, %.1f, %.1f]",
         enabled == JNI_TRUE ? "true" : "false",
         gains[0], gains[1], gains[2], gains[3], gains[4]);
}

JNIEXPORT jstring JNICALL
Java_com_notuapp_audio_NativeUsbEngine_nativeGetStats(JNIEnv* env, jobject) {
    std::string dec, usb;
    {
        std::lock_guard<std::mutex> lk(gEngine.hashMu);
        dec = gEngine.lastDecHash.empty() ? gEngine.shaDecoder.finalHex() : gEngine.lastDecHash;
        usb = gEngine.lastUsbHash.empty() ? gEngine.shaUsb.finalHex() : gEngine.lastUsbHash;
    }
    bool exact = (dec == usb && gEngine.usbHashedBytes.load() > 0);
    char buf[512];
    snprintf(buf, sizeof(buf),
             "running=%s frames=%llu urbs=%llu errs=%llu underruns=%llu lowBits=%llu exactMatch=%s peqActive=%s dec=%s usb=%s",
             gEngine.running.load() ? "true" : "false",
             (unsigned long long)gEngine.framesSubmitted.load(),
             (unsigned long long)gEngine.urbsSubmitted.load(),
             (unsigned long long)gEngine.urbErrors.load(),
             (unsigned long long)gEngine.underruns.load(),
             (unsigned long long)gEngine.nonZeroLowBits.load(),
             exact ? "true" : "false",
             gEngine.peqEnabled.load() ? "true" : "false",
             dec.c_str(), usb.c_str());
    return env->NewStringUTF(buf);
}

} // extern "C"
