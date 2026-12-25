#pragma once

#include <stddef.h>
#include <stdint.h>
#include <vector>

inline void packS16(const int16_t* in, size_t samples, int usbSubslotBytes, std::vector<uint8_t>& out) {
    if (usbSubslotBytes != 2 && usbSubslotBytes != 3 && usbSubslotBytes != 4) {
        out.clear();
        return;
    }
    out.resize(samples * (size_t)usbSubslotBytes);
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

inline void packS32(
    const int32_t* in,
    size_t samples,
    int srcBits,
    int usbSubslotBytes,
    std::vector<uint8_t>& out,
    uint64_t* outLowBits = nullptr
) {
    if (usbSubslotBytes != 2 && usbSubslotBytes != 3 && usbSubslotBytes != 4) {
        out.clear();
        return;
    }
    out.resize(samples * (size_t)usbSubslotBytes);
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
