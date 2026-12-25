#pragma once

#include <algorithm>
#include <math.h>
#include <stdint.h>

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
                    int32_t v = (int32_t)llround(y * 32768.0);
                    if (v < -32768) v = -32768;
                    if (v > 32767) v = 32767;
                    const uint16_t u = (uint16_t)(int16_t)v;
                    p[0] = u & 0xFF;
                    p[1] = (u >> 8) & 0xFF;
                    p += 2;
                } else if (subslotBytes == 3) {
                    int32_t v = (int32_t)llround(y * 8388608.0);
                    if (v < -8388608) v = -8388608;
                    if (v > 8388607) v = 8388607;
                    const uint32_t u = (uint32_t)v;
                    p[0] = u & 0xFF;
                    p[1] = (u >> 8) & 0xFF;
                    p[2] = (u >> 16) & 0xFF;
                    p += 3;
                } else {
                    int64_t v = llround(y * 2147483648.0);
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
