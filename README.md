# not-uapp: Samsung M15 5G + Kinera Celest Ruyi Bit-Perfect USB Audio & Dual-Profile DSP

Dual-profile Samsung audio manager and direct userspace `usbdevfs` bit-perfect USB DAC player (`com.notuapp.audio`) for **Samsung Galaxy M15 5G** (`SM-M156B`, Android 16 / One UI 8.5, MediaTek `mt6835`, non-rooted) + **Kinera Celest Ruyi** (`Realtek USB2.0 Audio`, `VID=0x0BDA`, `PID=0x4BE2`).

---

## 1. Architecture & Dual-Profile Design

| Profile | Trigger | Samsung DSP State | Audio Path |
| :--- | :--- | :--- | :--- |
| **USB DAC Attached (`AUDIO_PATH=6`)** | `USB_DEVICE_ATTACHED` / `BOOT_COMPLETED` / `verify-dac.ps1 -FixDsp` | `ADAPT_SOUND_SWITCH=false`, `EQUALIZER_PRESET_INDEX=0`, `VOLUME_NORMALIZATION_EFFECT=0`, `K2HD=0`, `SOUND_ALIVE=0`, `CONCERT_HALL=0`, Dolby Off | `not-uapp`: Direct `usbdevfs` (`iface=2` Headphone OUT `0x07`, 16-URB ASAP pipeline), bypassing `AudioFlinger`.<br>Other apps (Morphe/YouTube, system audio): `AudioOut_15` (`48000 Hz`, DSP-clean). |
| **Everyday Speaker / Bluetooth (`AUDIO_PATH=0 / 2`)** | `USB_DEVICE_DETACHED` (when session inactive) / `verify-dac.ps1 -RestoreEveryday` | `EQUALIZER_PRESET_INDEX=1` (Bass Boost), `VOLUME_NORMALIZATION_EFFECT=1`, `ADAPT_SOUND_SWITCH=true` (Preset `1` = Under 30 years old, `Gain 5,5,5,5,5,20,5,5,5,5,5,20`) | Standard Samsung speaker/BT pipeline (`Dolby_FX EN: 1, Profile: 9`, `SA-Action EQ: [0 0 5 4 0 -1 -1 -1 -1]`). |

### Key Technical Pieces (`android-app/`)
- **Userspace `usbdevfs` Engine ([usb_audio_engine.cpp](android-app/app/src/main/cpp/usb_audio_engine.cpp))**:
  - Claims UAC2 Control (`iface=0`) and Headphone AudioStreaming (`iface=2`, `epOut=0x07`), skipping Microphone (`iface=1`, `0x81`).
  - Uses 16-URB `USBDEVFS_URB_TYPE_ISO` | `USBDEVFS_URB_ISO_ASAP` pipeline (`POLLOUT` + `USBDEVFS_REAPURBNDELAY`), drains in-flight URBs before `setInterface(0)`, locks clock via UAC2 `SET_CUR`/`GET_CUR`, and configures `UsbDeviceConnection.setInterface()` in Java for xHCI bandwidth allocation.
  - Built with 16 KB ELF page alignment (`ANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON`, `-Wl,-z,max-page-size=16384`, `-Wl,-z,common-page-size=16384`, `useLegacyPackaging = false`, `pageSizeCompat=0` verified on Android 16).
- **Local FLAC/WAV ([decoders.c](android-app/app/src/main/cpp/decoders.c))**: Pure-integer `dr_flac` & `dr_wav` decoding (16/24/32-bit integer) without Android `MediaCodec` float rounding.
- **YouTube Share ([YouTubeResolver.kt](android-app/app/src/main/java/com/notuapp/audio/YouTubeResolver.kt), [MediaCodecStreamDecoder.kt](android-app/app/src/main/java/com/notuapp/audio/MediaCodecStreamDecoder.kt))**: `ACTION_SEND` (`text/plain`) + `NewPipeExtractor v0.26.4` (prefers `itag 251` Opus @ 48 kHz, fallback `itag 140` AAC @ 44.1 kHz with DRC off), streamed directly via `MediaExtractor`/`MediaCodec` into `usbdevfs` (`0` tracks in `AudioFlinger`).

---

## 2. Build Instructions & Tested Builder Versions

### Tested Builder Toolchain Versions

| Component | Verified Version / Configuration |
| :--- | :--- |
| **Host OS** | Windows 11 (`10.0 amd64`) |
| **JDK (Isolated)** | Eclipse Temurin OpenJDK `17.0.21.1+2` *(JDK 17 required; JDK 25 is incompatible with Gradle 8.13)* |
| **Gradle** | `8.13` |
| **Android Gradle Plugin (AGP)** | `8.10.0` |
| **Kotlin Android Plugin** | `2.1.20` |
| **Android SDK Platform** | `platforms;android-35` (`compileSdk = 35`, `targetSdk = 35`, `minSdk = 29`) |
| **Android SDK Build-Tools** | `35.0.0` |
| **Android NDK** | `27.3.13750724` (`arm64-v8a`, `ANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON`, `-Wl,-z,max-page-size=16384`, `-Wl,-z,common-page-size=16384`) |
| **CMake** | `3.22.1` |
| **Android Platform-Tools (`adb`)** | `37.0.3` |
| **App Dependencies** | `com.android.tools:desugar_jdk_libs_nio:2.1.5`, `com.github.teamnewpipe:NewPipeExtractor:v0.26.4` (JitPack), `com.squareup.okhttp3:okhttp:4.12.0`, `androidx.core:core-ktx:1.15.0`, `androidx.appcompat:appcompat:1.7.0`, `androidx.media:media:1.7.0`, bundled `dr_flac.h` & `dr_wav.h` |

### 1) Install Required Android SDK Packages

Using Android `cmdline-tools` (`sdkmanager`):

```powershell
sdkmanager --install "platforms;android-35" "build-tools;35.0.0" "ndk;27.3.13750724" "cmake;3.22.1" "platform-tools"
sdkmanager --licenses
```

### 2) Build `app-debug.apk`

**Windows (PowerShell):**

```powershell
$env:JAVA_HOME = 'C:\Path\To\jdk-17'
$env:ANDROID_HOME = 'C:\Path\To\android-sdk'
$env:GRADLE_USER_HOME = 'C:\Path\To\gradle-home'   # optional isolated cache

Set-Location .\android-app
& 'C:\Path\To\gradle-8.13\bin\gradle.bat' assembleDebug --no-daemon --max-workers=2
```

**Linux / macOS (Bash):**

```bash
export JAVA_HOME=/path/to/jdk-17
export ANDROID_HOME=/path/to/android-sdk

cd android-app
gradle assembleDebug --no-daemon
```

Output APK path: `android-app/app/build/outputs/apk/debug/app-debug.apk`.

### 3) Verify 16 KB Page-Size Compliance & Install

```powershell
# 1. Verify ELF LOAD segments in libnotuapp_usb.so inside APK are 0x4000-aligned (16 KB)
llvm-readelf -l path\to\extracted\lib\arm64-v8a\libnotuapp_usb.so

# 2. Verify APK ZIP alignment for 16 KB uncompressed shared libraries
zipalign -c -P 16 -v 4 android-app\app\build\outputs\apk\debug\app-debug.apk

# 3. Install and verify Android 16 PackageManager status (expects pageSizeCompat=0, extractNativeLibs=false)
adb install -r android-app\app\build\outputs\apk\debug\app-debug.apk
adb shell dumpsys package com.notuapp.audio | Select-String -Pattern 'pageSizeCompat|extractNativeLibs|primaryCpuAbi'
```

---

## 3. Verification Status (Updated 2026-12-07)

| Gate / Test | Status | Observed Evidence |
| :--- | :---: | :--- |
| **Gate T2** (Build & 16 KB Compat) | **PASS** | `app-debug.apk` compiles with `lib/arm64-v8a/libnotuapp_usb.so`; `llvm-readelf -l` all `LOAD` segments `0x4000`; `zipalign -c -P 16` exit `0`; device `pageSizeCompat=0`. |
| **Gate G1** (Samsung Provider Control) | **PASS** | App toggles `AdaptSoundProvider` (`false -> true -> false`) & `SAContentProvider` (`path=6` EQ=`0`, VolNorm=`0`) via Binder IPC. |
| **Gate G2 (Detached & Attached) / E2 & E3** | **PASS** | Unplug: `USB_DEVICE_DETACHED -> EVERYDAY_RESTORE adaptOk=true preset=Under 30 years old` (150 ms). Replug: `USB_DEVICE_ATTACHED -> USB_CLEAN adaptOk=true saOk=true preset=Off (no boost)` (95 ms); `verify-dac.ps1` exit `0`. |
| **Gate G3** (UAC2 Raw Descriptors) | **PASS** | Clock ID `30` (`[44100, 48000, 96000, 192000, 384000]`), Feature Unit ID `16` (Vol `-65.625..0.0 dB` + Mute writable), `alt=1` (16b), `alt=2` (24b), `alt=3` (32b). |
| **Gate G4** (44.1 kHz / 16-bit `usbfs`) | **PASS** | `GET_CUR=44100`, `alt=1`, `frames=132300`, `urbs=754`, `errs=0`, `underruns=0`, `shaMatch=true`. |
| **Gate G6** (48 / 96 / 192 kHz Lock) | **PASS** | All three rates locked `GET_CUR == target`, `errs=0`, `underruns=0`, `shaMatch=true` (`48k/16b`, `96k/24b`, `192k/24b`). |
| **Gate G5** (Kernel Rebind) | **PASS** | `USBDEVFS_CONNECT` on `iface=2` returned `0` (`iface=0` busy `-16`); `USB Headset Out` (`card=1;device=0`) restored in `dumpsys media.audio_policy`. |
| **E5** (Local FLAC 16-bit / 44.1 kHz) | **PASS** | *Evanescence - Bring Me To Life.flac*: `GET_CUR=44100`, `alt=1`, 30s SHA-256 `dec == usb`, `errs=0`, `underruns=0`, `AudioFlinger` matches = `0`. |
| **E6** (Local FLAC 24-bit / 96 kHz) | **PASS** | `GET_CUR=96000`, `alt=2` (`subslot=3`), `frames=1152000`, `lowBits=2292960` (>16-bit LSBs intact), SHA-256 `dec == usb`, `AudioFlinger` matches = `0`. |
| **E7** (YouTube Share `ACTION_SEND`) | **PASS** | `YT_RESOLVED itag=251` (`opus 160kbps 48kHz`), `GET_CUR=48000`, `alt=1`, 30s SHA-256 `dec == usb`, `errs=0`, `underruns=0`, `AudioFlinger` matches = `0`. |
| **E8** (Stop & Rebind + Adapt `false`) | **PASS** | `connect(iface2)=0`, `ADAPT_SOUND_SWITCH=false`, `SOUNDALIVE_AUDIO_PATH=6`, `USB Headset Out` restored. |
| **Tahap 0/1 & Gate T1 / E1** (Everyday Restore) | **PASS** | Pre-restore snapshot captured; `-RestoreEveryday` cleaned 3 residual keys (`null`), restored `EQUALIZER_PRESET_INDEX=1`, `VOLUME_NORMALIZATION_EFFECT=1`, `ADAPT_SOUND_SWITCH=true` (`Under 30 years old`, `Gain 5,5,5,5,5,20,5,5,5,5,5,20`), `SA-Action EQ: [0 0 5 4 0 -1 -1 -1 -1]`, `D-Action EN: 1 Profile: 9`; `verify-dac.ps1` exit `0`. |
| **E4** (Reboot with DAC Attached) | **OPTIONAL / NOT RUN** | `BOOT_COMPLETED` receiver implemented in [UsbDspReceiver.kt](android-app/app/src/main/java/com/notuapp/audio/UsbDspReceiver.kt); cold-reboot cycle skipped unless manually tested later. |

---

## 4. Repository Contents & ADB Script Usage

- [android-app/](android-app/): Android application + native C/C++ `usbdevfs` engine.
- [verify-dac.ps1](verify-dac.ps1): State-aware ADB audit and DSP restoration script:
  - Live audit: `.\verify-dac.ps1` (PASS depends on whether Ruyi DAC is plugged in or detached).
  - Apply USB DAC clean bypass: `.\verify-dac.ps1 -FixDsp`
  - Restore everyday Speaker/Bluetooth profile (when DAC is unplugged): `.\verify-dac.ps1 -RestoreEveryday` (alias `-RestoreSpeaker`)
  - Roll back to pre-restore Speaker baseline: `.\verify-dac.ps1 -Rollback`

---

## 5. Third-Party Licenses & Honest Verification Scope

- **Third-Party Licenses & References**:
  - `NewPipeExtractor v0.26.4` — GNU General Public License v3.0 (GPL-3.0). Redistributed binaries built with it must comply with GPLv3.
  - `OkHttp 4.12.0` — Apache License 2.0.
  - `dr_flac` & `dr_wav` (`mackron/dr_libs`) — Public Domain / MIT-0.
  - Optional architectural reference: `Ma145/decent-player` (consulted for `usbdevfs` ISO draining, silence pre-fill URBs, and UAC2 `SET_CUR`/`GET_CUR` ordering; `not-uapp` implements its own independent C++/Kotlin codebase).
- **Bus-Boundary Bit-Exact Proof**: SHA-256 verification (`dec == usb`) proves bit-identical PCM from `dr_flac`/`dr_wav` integer output all the way into the USB isochronous URBs (`usbdevfs`) with zero `AudioFlinger` tracks. Beyond the USB cable, no hardware S/PDIF/ADC capture probe was attached to the DAC's analog jack.
- **YouTube Stream Extraction Fragility**: `NewPipeExtractor` relies on YouTube web/client endpoints that periodically change (PoToken/SABR/bot checks) and requires periodic dependency updates.
