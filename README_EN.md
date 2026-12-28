# NabuSuper Kernel v3.0 + NabuSuper Control (Xiaomi Pad 5 / `nabu`)

> **Language / Язык:** [Русский (README.md)](README.md) | **English**

Self-contained **4-state adaptive power & performance universal kernel suite** for **Xiaomi Pad 5 (`nabu`, SM8150-AC / Snapdragon 860 / Adreno 640)** supporting both **HyperOS 3 / MIUI (Android 13-16)** and **Modern AOSP / LineageOS / crDroid (Android 14-17)** in a single auto-detecting AnyKernel3 package. Bundles **NabuSuper Control v3.0** and matching **KernelSU Manager** (`KernelSU Official v3.3.1 (UAPI 5)` for HyperOS 3, `KernelSU-Next v3.4.2` for AOSP).

---

## Companion Repositories (Xiaomi Pad 5 `nabu`)

- **GPU Userspace Drivers (OpenGL ES 3.2 V@0819 + OpenCL 3.0 + Turnip V32 Vulkan 1.3/1.4):** [Tsifrokayf/nabu-adreno640-drivers](https://github.com/Tsifrokayf/nabu-adreno640-drivers)
- **Hi-Res Audio (32-bit/384kHz Direct & LDAC 990kbps / aptX Adaptive):** [Tsifrokayf/nabu-hires-audio](https://github.com/Tsifrokayf/nabu-hires-audio)
- **Legacy Userspace Optimizer (superseded by NabuSuper v3.0 built-in kernel engine):** [Tsifrokayf/nabu-hardware-oc-optimizer](https://github.com/Tsifrokayf/nabu-hardware-oc-optimizer)

---

## 4-State Built-in Adaptive Engine (`v3.0`, `/sys/kernel/nabu_super/*`)

- **`SLEEP` (Screen-Off Deep Hibernation):** sleeps all heavy Big + Prime cores (`CPU 4-7`), drops all DDR/GPUBW/LLCC/L3 bus floors to `0`, enables GPU nap (`257 MHz`), caps E-cores at `1.11 GHz`, and stops polling (`0` wakeups).
- **`NORMAL` + `NORMAL_BOOST` (Eco Everyday + Load-Aware On-Demand Boost):** parks `CPU 6-7` and idle `CPU 4-5` (`1.61 GHz` light cap), lets E-cores drop to `300 MHz`, `DDR/LLCC/L3 = Auto (0)`, `AdrenoBoost = 0`, GPU nap ON (`150 MHz` idle); automatically wakes `CPU 4-7` up to `2.42/2.96 GHz` + `692 MHz GPU` only when real `CPU >= 65%` or `GPU >= 55%`, then smoothly sleeps cores back after calm.
- **`VIDEO` (4K60 HDR Hardware Eco per `video_list`):** auto-activates for checked video/browser apps (`Yandex Browser`, `YouTube`, `ReVanced`, `VLC`, `MX Player`, `AniLabX`, etc.), sleeping all heavy `CPU 4-7` cores (with smart 1-Big-core assist if E-cores hit >= 88% on heavy web pages), decoding 4K60 HDR on Qualcomm Venus VPU (`VP9 4K139`, `HEVC 4K10 HDR`, `H.264 4K120`) with `DDR = 0`, `AdrenoBoost = 0`, and `GPU <= 345/257 MHz`.
- **`GAME` (Strict Checked-Only Game Mode per `game_list`):** activates strictly for checked apps in the `Games` tab by default (`auto_detect_engines = 0`), waking `CPU 4-7`, pinning `TOP_TID -> CPU 7 (2.96 GHz)`, `GFX_TID -> CPU 6 (2.42 GHz)`, workers `-> CPU 4-5`, exiling background `-> CPU 0-2`, ZSTD background reclaim, and engaging `DDR/GPUBW 7980`, `LLCC 9155`, `L3 902/1075`, `GPU 692 MHz (no_nap)`, `AdrenoBoost 2` with `48 °C` thermal guard.
- **Root & SUSFS (3D/Turnip-safe):**
  - **HyperOS 3 (`4.14.180`):** built-in **BakaSU (`35262 / UAPI 5`) + SUSFS v2.3.0** (`umount_modules = false`), fully compatible with official **KernelSU v3.3.1 (`32680-5`)** (do not upgrade manager to v3.3.2 UAPI 7).
  - **AOSP (`4.14.357`):** built-in **KernelSU-Next v3.3.0 (`33476`) + SUSFS v2.3.0** with `/vendor/lib*` 3D guard, compatible with **KernelSU-Next v3.4.2**.
- **Bundled `NabuSuperControl-v3.0.apk`:** 5-tab adaptive UI (`Overview`, `Games`, `Game Mode`, `Video 4K Eco`, `Display & Power`), **built-in GitHub OTA Updater** for both Control APK and Kernel (HOS3/AOSP auto-detect, SHA-256 verification against `SHA256SUMS`, auto `boot` backup to Download, live `magiskboot` repack preserving ROM ramdisk, post-flash SHA-256 readback check), per-app selectors for BOTH `game_list` and `video_list`, live active Big/Prime core counter, **Battery Health** card (actual vs design mAh, BMS SOH%, cycles, internal resistance mOhm, live charger input W), **Memory & UFS 3.1 Storage Health** card (SLC/TLC wear & Pre-EOL with HOS3 `ufshcd` health descriptor fix, F2FS lifetime writes, I/O errors, RAM/ZRAM), **Live Charger Wattmeter & Charge/Discharge Analyzer** (USB-C input W across USB-PD PPS / Mi Turbo 33W 2:1 Charge Pump, net battery W, system draw, %/h, ETA, session min/avg/peak, SMB5 thermal throttle, and 1-tap optimization advice), guided **Battery Calibration Mode** (`qpnp-fg-gen4` BMS 3-stage cycle + `batterystats --reset`), 60/Adaptive/120 Hz refresh switch, 1-tap 7-flag Chromium 4K HW Eco browser optimizer, live HWC/DSPP PCC 4x4 color calibration (`SurfaceFlinger 1015`), AC charging bypass (`input_suspend`), and boot-apply.

---

## Verified A/B Benchmarks (Xiaomi Pad 5 `nabu`, HyperOS 3 `OS3.0.304.0`, Turnip V32)

| Benchmark / Game | Metric | Stock (`4.14.180-moon-os3`) | NabuSuper v2.0 | Delta |
|---|---|---:|---:|---:|
| **FlatOut: Ultimate Carnage** (DXVK Vulkan) | Average FPS | 45.76 | **52.25** | **+14.2%** |
| **FlatOut: Ultimate Carnage** | Median / 1% Low | 40.05 / 29.09 | **59.95 / 34.17** | **+49.7% / +17.5%** |
| **FlatOut: Ultimate Carnage** | Jank frames | 31.26% | **14.69%** | **-53.0%** |
| **ReStory** (Unity 3D Workshop) | Avg / 1% Low FPS | 26.41 / 11.25 | **27.62 / 19.92** | **+4.6% / +77.1%** |
| **ReStory** (Unity 3D Workshop) | Worst frame spike | 124.9 ms | **50.3 ms** | **-59.8%** |
| **GravityMark 1.90** (Vulkan, 1600x900) | Score / FPS | 1,179 (7.0 FPS) | **1,259 (7.5 FPS)** | **+6.8%** |
| **CPDT 2.4.0** (1 GB Direct I/O) | Seq Read | 832.1 MB/s | **1.01 GB/s** (peak 1.41) | **+24.3%** |
| **Native CPU / RAM / EROFS** | 1T / STREAM / EROFS | 329.6 / 17.53 / 243.4 | **355.2 / 18.29 / 625.1** | **+7.8% / +4.3% / 2.57x** |

---

## Installation

1. Flash `NabuSuper-Universal-v3.0-AnyKernel3.zip` in **Horizon Kernel Flasher**, **Franco Kernel Manager**, **TWRP**, or **OrangeFox** (auto-selects HOS3 vs AOSP and installs both **NabuSuper Control v3.0** and the matching **KernelSU Manager**).
2. Reboot and grant root access to **NabuSuper** inside **KernelSU** -> **Superuser** (1 toggle).
3. *(Optional)* Disable legacy `nabu_perf_optimizer` modules.

## License

Kernel patches: **GPL-2.0-only**. `NabuSuper Control`: **MIT**.
