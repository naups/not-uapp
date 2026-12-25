#include <jni.h>
#include <android/log.h>
#include <errno.h>
#include <math.h>
#include <sys/ioctl.h>
#include <unistd.h>
#include <algorithm>
#include <string>
#include <vector>

#define DR_FLAC_NO_STDIO
#include "dr_flac.h"
#define DR_WAV_NO_STDIO
#include "dr_wav.h"

#include "pcm_pack.h"
#include "usb_audio_engine.h"

#define TAG "NotUappNative"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

#ifndef USBDEVFS_GET_SPEED
#define USBDEVFS_GET_SPEED _IO('U', 31)
#endif

struct FdReader {
    int fd;
};

static size_t fdReadCb(void* pUser, void* pBuf, size_t bytesToRead) {
    auto* r = static_cast<FdReader*>(pUser);
    uint8_t* dst = static_cast<uint8_t*>(pBuf);
    size_t total = 0;
    while (total < bytesToRead) {
        ssize_t n = read(r->fd, dst + total, bytesToRead - total);
        if (n > 0) {
            total += (size_t)n;
        } else if (n < 0 && errno == EINTR) {
            continue;
        } else {
            break;
        }
    }
    return total;
}

static bool fdSeek(int fd, int offset, int origin) {
    int whence = (origin == 0) ? SEEK_SET : ((origin == 1) ? SEEK_CUR : SEEK_END);
    return lseek64(fd, offset, whence) >= 0;
}

static bool fdTell(int fd, int64_t* pCursor) {
    off64_t pos = lseek64(fd, 0, SEEK_CUR);
    if (pos < 0) return false;
    *pCursor = (int64_t)pos;
    return true;
}

static drflac_bool32 flacSeekCb(void* u, int off, drflac_seek_origin o) {
    return fdSeek(static_cast<FdReader*>(u)->fd, off, (int)o) ? DRFLAC_TRUE : DRFLAC_FALSE;
}
static drflac_bool32 flacTellCb(void* u, drflac_int64* cur) {
    int64_t pos = 0;
    if (!fdTell(static_cast<FdReader*>(u)->fd, &pos)) return DRFLAC_FALSE;
    *cur = (drflac_int64)pos;
    return DRFLAC_TRUE;
}
static drwav_bool32 wavSeekCb(void* u, int off, drwav_seek_origin o) {
    return fdSeek(static_cast<FdReader*>(u)->fd, off, (int)o) ? DRWAV_TRUE : DRWAV_FALSE;
}
static drwav_bool32 wavTellCb(void* u, drwav_int64* cur) {
    int64_t pos = 0;
    if (!fdTell(static_cast<FdReader*>(u)->fd, &pos)) return DRWAV_FALSE;
    *cur = (drwav_int64)pos;
    return DRWAV_TRUE;
}

extern "C" {

JNIEXPORT jint JNICALL
Java_com_notuapp_audio_NativeUsbEngine_nativeGetUsbSpeed(JNIEnv*, jobject, jint fd) {
    int rc = ioctl(fd, USBDEVFS_GET_SPEED, nullptr);
    return (rc < 0) ? -errno : rc;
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
    if (!isValidStreamParams(fd, sampleRate, subslotBytes, maxPacketSize, packetsPerSec) || durationMs <= 0) {
        return env->NewStringUTF("ERROR invalid sine probe parameters");
    }

    std::lock_guard<std::mutex> lifeLk(gEngine.lifecycleMu);
    uint64_t totalFrames = (uint64_t)sampleRate * (uint64_t)durationMs / 1000ULL;
    uint64_t hashFrames = std::min<uint64_t>(totalFrames, (uint64_t)sampleRate * 30ULL);
    gEngine.prepareSessionLocked(fd, endpoint, sampleRate, subslotBytes, maxPacketSize, packetsPerSec, subslotBytes * 8, hashFrames);

    const double twoPiFreq = 2.0 * M_PI * 1000.0 / (double)sampleRate;
    constexpr size_t BATCH_FRAMES = 1024;
    std::vector<int32_t> s32(BATCH_FRAMES * 2);
    std::vector<uint8_t> packed;

    auto fillBatch = [&](uint64_t startFrame) {
        for (size_t i = 0; i < BATCH_FRAMES; ++i) {
            int32_t v = (int32_t)llround(sin(twoPiFreq * (double)(startFrame + i)) * 0.1 * 2147483647.0);
            s32[i * 2] = v;
            s32[i * 2 + 1] = v;
        }
        packS32(s32.data(), BATCH_FRAMES * 2, subslotBytes * 8, subslotBytes, packed);
    };

    gEngine.running.store(true);
    uint64_t genFrames = 0;
    for (int pre = 0; pre < 8 && genFrames < totalFrames + 4096; ++pre) {
        fillBatch(genFrames);
        gEngine.pushRing(packed.data(), packed.size());
        genFrames += BATCH_FRAMES;
    }

    gEngine.pumpThread = std::thread([totalFrames] {
        gEngine.pumpLoop(4, totalFrames, false);
    });

    while (genFrames < totalFrames + 4096 && !gEngine.stopReq.load() && gEngine.running.load()) {
        fillBatch(genFrames);
        if (gEngine.pushRing(packed.data(), packed.size()) == 0) break;
        genFrames += BATCH_FRAMES;
    }
    gEngine.eofFlag.store(true);
    if (gEngine.pumpThread.joinable()) gEngine.pumpThread.join();

    std::string decHash, usbHash;
    {
        std::lock_guard<std::mutex> hlk(gEngine.hashMu);
        decHash = gEngine.decHasher.fullHex;
        usbHash = gEngine.usbHasher.fullHex;
    }
    char summary[512];
    snprintf(summary, sizeof(summary),
             "rate=%d bits=%d frames=%llu urbs=%llu errs=%llu underruns=%llu shaMatch=%s dec=%s usb=%s",
             sampleRate, subslotBytes * 8,
             (unsigned long long)gEngine.framesSubmitted.load(),
             (unsigned long long)gEngine.urbsSubmitted.load(),
             (unsigned long long)gEngine.urbErrors.load(),
             (unsigned long long)gEngine.underruns.load(),
             (decHash == usbHash && !usbHash.empty()) ? "true" : "false",
             decHash.c_str(), usbHash.c_str());
    return env->NewStringUTF(summary);
}

JNIEXPORT jintArray JNICALL
Java_com_notuapp_audio_NativeUsbEngine_nativeProbeAudioFile(JNIEnv* env, jobject, jint fileFd, jboolean isWav) {
    lseek64(fileFd, 0, SEEK_SET);
    FdReader reader{fileFd};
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
    if (fileFd < 0 || !isValidStreamParams(usbFd, sampleRate, usbSubslotBytes, maxPacketSize, packetsPerSec)) {
        return JNI_FALSE;
    }

    std::lock_guard<std::mutex> lifeLk(gEngine.lifecycleMu);
    gEngine.prepareSessionLocked(
        usbFd, endpoint, sampleRate, usbSubslotBytes, maxPacketSize, packetsPerSec, srcBits,
        (uint64_t)sampleRate * 30ULL
    );

    int dupFd = dup(fileFd);
    if (dupFd < 0) return JNI_FALSE;
    lseek64(dupFd, 0, SEEK_SET);

    gEngine.running.store(true);
    gEngine.decodingActive.store(true);
    gEngine.peqResetPending.store(true);
    gEngine.pumpThread = std::thread([] { gEngine.pumpLoop(8, 0, true); });

    gEngine.fileThread = std::thread([dupFd, isWav, srcBits, usbSubslotBytes] {
        FdReader reader{dupFd};
        std::vector<int16_t> s16Buf(2048 * 2);
        std::vector<int32_t> s32Buf(2048 * 2);
        std::vector<uint8_t> packed;

        auto runDecodeLoop = [&](uint64_t totalFrames, auto seekFn, auto readS16Fn, auto readS32Fn) {
            gEngine.totalSrcFrames.store(totalFrames);
            while (!gEngine.stopReq.load() && gEngine.running.load()) {
                int64_t seekTo = gEngine.pendingSeekFrame.exchange(-1);
                if (seekTo >= 0) {
                    uint64_t clamped = (uint64_t)std::min<int64_t>(seekTo, (int64_t)totalFrames);
                    if (seekFn(clamped)) {
                        gEngine.clearRingAndResetHashes();
                        gEngine.peqResetPending.store(true);
                        gEngine.playbackBaseFrame.store(clamped);
                        gEngine.framesPlayedSinceBase.store(0);
                        gEngine.decodedFrames.store(clamped);
                    }
                }
                if (srcBits == 16) {
                    uint64_t n = readS16Fn(2048, s16Buf.data());
                    if (n == 0) break;
                    size_t samples = (size_t)n * 2;
                    if (usbSubslotBytes == 2) {
                        gEngine.pushRing(reinterpret_cast<const uint8_t*>(s16Buf.data()), samples * 2);
                    } else {
                        packS16(s16Buf.data(), samples, usbSubslotBytes, packed);
                        gEngine.pushRing(packed.data(), packed.size());
                    }
                    gEngine.decodedFrames.fetch_add(n);
                } else {
                    uint64_t n = readS32Fn(2048, s32Buf.data());
                    if (n == 0) break;
                    uint64_t low = 0;
                    packS32(s32Buf.data(), (size_t)n * 2, srcBits, usbSubslotBytes, packed, &low);
                    gEngine.pushRing(packed.data(), packed.size(), &low, srcBits);
                    gEngine.decodedFrames.fetch_add(n);
                }
            }
        };

        if (isWav) {
            drwav wav;
            if (drwav_init(&wav, fdReadCb, wavSeekCb, wavTellCb, &reader, nullptr)) {
                if (wav.channels == 2) {
                    runDecodeLoop(
                        wav.totalPCMFrameCount,
                        [&](uint64_t f) { return drwav_seek_to_pcm_frame(&wav, f); },
                        [&](uint64_t count, int16_t* dst) { return drwav_read_pcm_frames_s16(&wav, count, dst); },
                        [&](uint64_t count, int32_t* dst) { return drwav_read_pcm_frames_s32(&wav, count, dst); }
                    );
                } else {
                    LOGE("Unsupported WAV channel count: %u", wav.channels);
                }
                drwav_uninit(&wav);
            }
        } else {
            drflac* flac = drflac_open(fdReadCb, flacSeekCb, flacTellCb, &reader, nullptr);
            if (flac) {
                if (flac->channels == 2) {
                    runDecodeLoop(
                        flac->totalPCMFrameCount,
                        [&](uint64_t f) { return drflac_seek_to_pcm_frame(flac, f); },
                        [&](uint64_t count, int16_t* dst) { return drflac_read_pcm_frames_s16(flac, count, dst); },
                        [&](uint64_t count, int32_t* dst) { return drflac_read_pcm_frames_s32(flac, count, dst); }
                    );
                } else {
                    LOGE("Unsupported FLAC channel count: %u", flac->channels);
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

JNIEXPORT jboolean JNICALL
Java_com_notuapp_audio_NativeUsbEngine_nativeStartPcmStream(
    JNIEnv*, jobject, jint usbFd, jint endpoint, jint sampleRate, jint usbSubslotBytes,
    jint maxPacketSize, jint packetsPerSec
) {
    if (!isValidStreamParams(usbFd, sampleRate, usbSubslotBytes, maxPacketSize, packetsPerSec)) {
        return JNI_FALSE;
    }

    std::lock_guard<std::mutex> lifeLk(gEngine.lifecycleMu);
    gEngine.prepareSessionLocked(
        usbFd, endpoint, sampleRate, usbSubslotBytes, maxPacketSize, packetsPerSec, 16,
        (uint64_t)sampleRate * 30ULL
    );
    gEngine.running.store(true);
    gEngine.peqResetPending.store(true);
    gEngine.pumpThread = std::thread([] { gEngine.pumpLoop(8, 0, true); });
    return JNI_TRUE;
}

JNIEXPORT jint JNICALL
Java_com_notuapp_audio_NativeUsbEngine_nativeWritePcmBytes(
    JNIEnv* env, jobject, jbyteArray data, jint offset, jint length
) {
    if (!gEngine.running.load() || gEngine.stopReq.load() || data == nullptr || offset < 0 || length <= 0) {
        return -1;
    }
    jsize arrLen = env->GetArrayLength(data);
    if (offset > arrLen - length) return -1;

    const int subslot = gEngine.subslotBytes.load();
    if (subslot == 2) {
        std::vector<uint8_t> tmp((size_t)length);
        env->GetByteArrayRegion(data, offset, length, reinterpret_cast<jbyte*>(tmp.data()));
        if (env->ExceptionCheck()) {
            env->ExceptionClear();
            return -1;
        }
        size_t written = gEngine.pushRing(tmp.data(), (size_t)length);
        if (!gEngine.running.load() || gEngine.stopReq.load()) return -1;
        return (jint)written;
    }

    const size_t samples = (size_t)length / 2;
    if (samples == 0) return 0;
    if (gEngine.writeS16Scratch.size() < samples) gEngine.writeS16Scratch.resize(samples);
    env->GetByteArrayRegion(data, offset, (jint)(samples * 2), reinterpret_cast<jbyte*>(gEngine.writeS16Scratch.data()));
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        return -1;
    }
    packS16(gEngine.writeS16Scratch.data(), samples, subslot, gEngine.writePackedScratch);
    if (gEngine.writePackedScratch.empty()) return -1;
    size_t writtenPacked = gEngine.pushRing(gEngine.writePackedScratch.data(), gEngine.writePackedScratch.size());
    if (!gEngine.running.load() || gEngine.stopReq.load()) return -1;
    return (jint)((writtenPacked / (size_t)subslot) * 2);
}

JNIEXPORT void JNICALL
Java_com_notuapp_audio_NativeUsbEngine_nativeMarkPcmEof(JNIEnv*, jobject) {
    gEngine.eofFlag.store(true);
}

JNIEXPORT void JNICALL
Java_com_notuapp_audio_NativeUsbEngine_nativeFlushPcmStream(JNIEnv*, jobject) {
    gEngine.flushForStreamSeek();
}

JNIEXPORT void JNICALL
Java_com_notuapp_audio_NativeUsbEngine_nativeSetPaused(JNIEnv*, jobject, jboolean isPaused) {
    gEngine.paused.store(isPaused == JNI_TRUE);
    gEngine.cv.notify_all();
}

JNIEXPORT void JNICALL
Java_com_notuapp_audio_NativeUsbEngine_nativeSeekMs(JNIEnv*, jobject, jlong positionMs) {
    int sr = gEngine.sampleRate.load();
    if (!gEngine.running.load() || sr <= 0) return;
    if (!gEngine.decodingActive.load()) {
        gEngine.flushForStreamSeek();
        return;
    }
    int64_t clampedMs = positionMs < 0 ? 0 : (int64_t)positionMs;
    int64_t targetFrame = (clampedMs * (int64_t)sr) / 1000LL;
    gEngine.pendingSeekFrame.store(targetFrame);
    gEngine.cv.notify_all();
}

JNIEXPORT jlongArray JNICALL
Java_com_notuapp_audio_NativeUsbEngine_nativeGetPlaybackProgress(JNIEnv* env, jobject) {
    int sr = gEngine.sampleRate.load();
    if (sr <= 0) sr = 48000;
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
    bool exact = false;
    uint64_t usbBytes = gEngine.usbHasher.bytes.load();
    uint64_t limBytes = gEngine.hashLimitBytes.load();
    bool isRunning = gEngine.running.load();
    {
        std::lock_guard<std::mutex> lk(gEngine.hashMu);
        if (!isRunning || (limBytes > 0 && usbBytes >= limBytes)) {
            dec = gEngine.decHasher.fullHex.empty() ? gEngine.decHasher.full.finalHex() : gEngine.decHasher.fullHex;
            usb = gEngine.usbHasher.fullHex.empty() ? gEngine.usbHasher.full.finalHex() : gEngine.usbHasher.fullHex;
            exact = (dec == usb && usbBytes > 0);
        } else if (!gEngine.decHasher.earlyHex.empty() && !gEngine.usbHasher.earlyHex.empty()) {
            dec = gEngine.decHasher.earlyHex;
            usb = gEngine.usbHasher.earlyHex;
            exact = (dec == usb);
        } else {
            dec = gEngine.decHasher.full.finalHex();
            usb = gEngine.usbHasher.full.finalHex();
            exact = false;
        }
    }
    char buf[512];
    snprintf(buf, sizeof(buf),
             "running=%s frames=%llu urbs=%llu errs=%llu underruns=%llu lowBits=%llu exactMatch=%s peqActive=%s disconnected=%s dec=%s usb=%s",
             isRunning ? "true" : "false",
             (unsigned long long)gEngine.framesSubmitted.load(),
             (unsigned long long)gEngine.urbsSubmitted.load(),
             (unsigned long long)gEngine.urbErrors.load(),
             (unsigned long long)gEngine.underruns.load(),
             (unsigned long long)gEngine.nonZeroLowBits.load(),
             exact ? "true" : "false",
             gEngine.peqEnabled.load() ? "true" : "false",
             gEngine.disconnected.load() ? "true" : "false",
             dec.c_str(), usb.c_str());
    return env->NewStringUTF(buf);
}

} // extern "C"
