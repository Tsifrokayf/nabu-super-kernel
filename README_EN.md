# NabuSuper Kernel v2.0 + NabuSuper Control (Xiaomi Pad 5 / `nabu`)

> **Language / Язык:** [Русский (README.md)](README.md) | **English**

Self-contained high-performance universal kernel suite for **Xiaomi Pad 5 (`nabu`, SM8150-AC / Snapdragon 860 / Adreno 640)** supporting both **HyperOS 3 / MIUI (Android 13-16)** and **Modern AOSP / LineageOS / crDroid (Android 14-17)** in a single auto-detecting AnyKernel3 package. Each AnyKernel3 zip bundles and auto-installs **NabuSuper Control v2.0** plus the matching **KernelSU Manager** (**KernelSU Official v3.3.1 (UAPI 5)** for HyperOS 3 and **KernelSU-Next v3.4.2** for AOSP).

All hardware overclocks, bus/memory floors, scheduler tuning, and the Auto Game Mode engine are compiled natively directly into both kernels (`drivers/misc/nabu_super_tune.c` + 14 kernel subsystem patches). Zero external performance modules are required.

---

## Companion Repositories (Xiaomi Pad 5 `nabu`)

- **GPU Userspace Drivers (OpenGL ES 3.2 V@0819 + OpenCL 3.0 + Turnip V32 Vulkan 1.3/1.4):** [Tsifrokayf/nabu-adreno640-drivers](https://github.com/Tsifrokayf/nabu-adreno640-drivers)
- **Hi-Res Audio (32-bit/384kHz Direct & LDAC 990kbps / aptX Adaptive):** [Tsifrokayf/nabu-hires-audio](https://github.com/Tsifrokayf/nabu-hires-audio)
- **Legacy Userspace Optimizer (superseded by NabuSuper v2.0 built-in kernel engine):** [Tsifrokayf/nabu-hardware-oc-optimizer](https://github.com/Tsifrokayf/nabu-hardware-oc-optimizer)

---

## Key Built-in Features (`v2.0`)

- **Built-in Auto Game Mode (`/sys/kernel/nabu_super/*`):**
  - Zero-drain screen-off sleep (`msm_drm_register_client`).
  - Auto-detects Unity, IL2CPP, Unreal, Godot, SDL2, DXVK, Box64/Winlator, Cocos games + custom packages in `game_list`.
  - Unisolates `CPU 6-7` via `core_ctl_set_boost(true)` during gameplay, pins main thread (`UnityMain`) strictly to **Prime `CPU 7` (2.96 GHz)**, GFX worker to **Big `CPU 6` (2.42 GHz)**, remaining workers to **Big `CPU 4-5`**, and exiles non-game user apps to **E-cores `CPU 0-2`**.
  - Compresses idle background apps (`oom_score_adj >= 200`) into **ZSTD ZRAM** (`nabu_reclaim_task_anon`) on game start and locks `DDR/GPUBW 7980 MB/s` with a configurable `48 °C` board thermal guard.
  - Restores idle clocks, `6881 MB/s` DDR floor, and full cpusets automatically on exit or screen off.
- **Built-in Hardware Overclock & Floors:** Adreno 640 `692 MHz` OC + `150 MHz` idle OPP injector, `adrenoboost=2`, `force_no_nap=1`, `bus_split=0`, `idle_timer=150 ms`, anti-ping-pong `schedutil`, UFS `300 MHz` lock (WriteBooster SLC flush preserved), ZSTD ZRAM (`4.78-4.86:1`), `fq_codel + BBR`, KCAL v4, tablet debloat.
- **Root & SUSFS (3D/Turnip-safe):**
  - **HyperOS 3 (`4.14.180`):** built-in **BakaSU (`35262 / UAPI 5`) + SUSFS v2.3.0** (`umount_modules = false`), fully compatible with official **KernelSU v3.3.1 (`32680-5`)** and `ksud 3.3.1` (stay on v3.3.1; do not upgrade manager to v3.3.2 UAPI 7).
  - **AOSP (`4.14.357`):** built-in **KernelSU-Next v3.3.0 (`33476`) + SUSFS v2.3.0** with `/vendor/lib*` 3D guard, compatible with **KernelSU-Next v3.4.2**.
- **Bundled `NabuSuperControl-v2.0.apk` (`65 KB`):** 5-tab adaptive tablet/portrait UI (`Overview`, `Games`, `Game Mode`, `Video 4K Eco`, `Display & Power`), live telemetry & wattmeter, searchable installed apps list to add/toggle any game, kernel tuning controls, **Video 4K Eco mode** (Qualcomm Venus VPU 4K60 HDR, 60/Adaptive/120 Hz refresh switch, eco CPU/GPU/DDR caps, HWC cinema/night video color presets, and one-tap 7-flag 4K HW Eco browser optimizer for Yandex Browser / Chrome / Brave / Kiwi / Vivaldi), live **hardware HWC/DSPP PCC 4x4 color calibration** (`SurfaceFlinger 1015`), AC charging bypass (`input_suspend`), and boot-apply.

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

1. Flash `NabuSuper-Universal-v2.0-AnyKernel3.zip` in **Horizon Kernel Flasher**, **Franco Kernel Manager**, **TWRP**, or **OrangeFox** (auto-selects HOS3 vs AOSP and installs both **NabuSuper Control v2.0** and the matching **KernelSU Manager**).
2. Reboot and grant root access to **NabuSuper** inside **KernelSU** -> **Superuser** (1 toggle).
3. *(Optional)* Disable legacy `nabu_perf_optimizer` modules.

## License

Kernel patches: **GPL-2.0-only**. `NabuSuper Control`: **MIT**.
