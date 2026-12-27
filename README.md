# NabuSuper Kernel v2.0 + Control App (Xiaomi Pad 5 / `nabu`)

Self-contained high-performance universal kernel suite for **Xiaomi Pad 5 (`nabu`, SM8150-AC / Snapdragon 860 / Adreno 640)** supporting both **HyperOS 3 / MIUI (Android 13-16)** and **Modern AOSP / LineageOS / crDroid (Android 14-17)** in a single auto-detecting AnyKernel3 package, bundled with the native **NabuSuper Control** companion APK.

Unlike legacy module-based tweaks, **all hardware overclocks, bus/memory floors, scheduler tuning, and the Auto Game Mode engine are compiled directly into both kernels** (`drivers/misc/nabu_super_tune.c` + 13 kernel subsystem patches). Zero external performance modules or background shell daemons are required.

---

## Companion Repositories (Xiaomi Pad 5 `nabu`)

- **GPU Userspace Drivers (OpenGL ES 3.2 V@0819 + OpenCL 3.0 + Turnip V32 Vulkan 1.3/1.4):** [Tsifrokayf/nabu-adreno640-drivers](https://github.com/Tsifrokayf/nabu-adreno640-drivers)
- **Hi-Res Audio (32-bit/384kHz Direct & LDAC 990kbps / aptX Adaptive):** [Tsifrokayf/nabu-hires-audio](https://github.com/Tsifrokayf/nabu-hires-audio)
- **Legacy Userspace Optimizer (superseded by NabuSuper v2.0 built-in kernel engine):** [Tsifrokayf/nabu-hardware-oc-optimizer](https://github.com/Tsifrokayf/nabu-hardware-oc-optimizer)

---

## What Is Built Directly Into Both Kernels (`v2.0`)

### 1. Built-in Auto Game Mode & Core Isolation (`drivers/misc/nabu_super_tune.c`)
Controlled via `/sys/kernel/nabu_super/*` and the bundled **NabuSuper Control** APK:
- **Zero-drain screen-off sleep:** registered with `msm_drm_register_client`; pauses polling completely when the panel turns off.
- **Automatic game detection:** detects foreground `top-app` processes using game-engine VMAs (`libunity.so`, `libil2cpp.so`, `libUE4.so`, `libUE5.so`, `libUnreal`, `libgodot`, `libSDL2`, `libdxvk`, `libGravityMark`, `libbox64`, `libfex`, `libwinlator`, `libcocos`) plus any manually added package in `/sys/kernel/nabu_super/game_list`.
- **Top-Core `CPU 4-7` isolation + E-Core `CPU 0-2` OS offloading:**
  - Heaviest game thread (main/simulation) pinned to **Prime `CPU 7` (2.96 GHz, nice `-15`)**.
  - Second heaviest thread (render/GFX worker) pinned to **Big `CPU 6` (2.42 GHz, nice `-12`)**.
  - Remaining game threads isolated strictly on **Big `CPU 4-5` (2.42 GHz, nice `-10`)** (preventing Unity/Unreal/DXVK worker drift onto slow A55 E-cores).
  - All other user apps exiled to **E-cores `CPU 0-2`**, intersected cleanly with `cpuset_cpus_allowed`.
- **In-kernel ZSTD background compression (`nabu_reclaim_task_anon`):** compresses idle background apps (`oom_score_adj >= 200`) into ZSTD ZRAM on game launch, freeing ~230+ MB instantaneously and eliminating mid-game allocation stalls.
- **Dynamic top-cluster boost + 48 °C thermal guard:** locks Big `2.42 GHz`, Prime `2.96 GHz`, and LPDDR4X/GPUBW `7980 MB/s` while gaming, dropping top boost safely if board temperature reaches the configurable ceiling (default `48 °C`, resumes at `-3 °C` hysteresis).
- **Automatic cleanup:** restores full cpusets, idle CPU floors, and `6881 MB/s` DDR floor immediately on game exit or screen off.

### 2. Built-in Hardware Overclock, Bus Floors & Bloat Removal
- **Adreno 640 `692 MHz` OC + `150 MHz` Idle OPP (`drivers/gpu/msm/adreno.c`):** natively injects the 692 MHz top OPP (`0x141`) and 150 MHz idle OPP (`0x30`) even on stock `vendor_boot` DTBs (idempotent on already-patched DTBs).
- **KGSL & AdrenoBoost defaults:** `adrenoboost = 2`, `force_no_nap = 1`, `bus_split = 0`, `idle_timer = 150 ms`.
- **Anti-ping-pong `schedutil` & WALT tuning:** `up_rate_limit_us = 500`, `down_rate_limit_us = 25000 / 35000`, `hispeed_load = 45/35/30` (HOS3), `core_ctl` `min_cpus = 3` (Big) / `1` (Prime), `sched_min_task_util_for_boost = 15`, `sched_lib_name` Unity/UE/DXVK + `sched_lib_mask_force = 240`.
- **LPDDR4X / GPUBW / LLCC / L3 floors (`nabu_devfreq_set_floor`):** enforced at boot (`6881 MB/s` DDR/GPUBW, `9155 MB/s` LLCC, `902/1075 MHz` L3) and raised to `7980 MB/s` during gameplay.
- **UFS 3.1 `300 MHz` clock lock (`drivers/scsi/ufs/ufshcd.c`):** disables aggressive UFS clock downscaling while preserving `hibern8_on_idle` for WriteBooster SLC cache flush.
- **Memory & Network defaults:** ZSTD ZRAM default compressor (`4.78-4.86:1` ratio), `vm_swappiness = 80`, `vfs_cache_pressure = 40`, `vm_dirty_ratio = 30`, `page_cluster = 0`, `fq_codel` + `BBR`.
- **Tablet hardware debloat & debug strip:** removed unused phone-only drivers (vibration/haptics, pop-up motor, fingerprint, serial/COM, unused GNSS) and heavy KGSL/list-debug profiling hooks (`QCOM_KGSL_GPU_WORK_PERIOD`, `QCOM_KGSL_A640_CTX_PROFILE_TEST`, `MIUI_ZRAM_MEMORY_TRACKING`, `DEBUG_LIST`).
- **3D Vulkan/Turnip SUSFS compatibility (AOSP 4.14.357):** fixed SUSFS `/vendor/lib*` umount conflict that crashed Turnip/Adreno 3D drivers.
- **KCAL v4 display calibration** (`/sys/module/msm_drm/parameters/kcal_*`) built into both kernels.

---

## Companion App: NabuSuper Control (`v2.0`)

A lightweight (`53 KB`), zero-dependency native Android utility bundled directly inside every AnyKernel3 zip (auto-installed on flash or available as a standalone APK):
- **Overview (`Обзор`):** live Game Mode status (`IDLE` / active game `PID`, `TOP_TID -> CPU 7`, `GFX_TID -> CPU 6`), real-time CPU/GPU/LPDDR4X/GPUBW/ZSTD/thermal/battery telemetry, one-tap ZSTD background reclaim.
- **Games & Apps (`Игры`):** searchable list of all installed apps with icons, toggle any app into `/sys/kernel/nabu_super/game_list` if auto-detection misses it, plus inline manual package ID entry.
- **Engine Tuning (`Режим игры`):** live toggles for Auto Game Mode, `4-7` Core Isolation, Top-Cluster Boost, ZSTD Reclaim, `LPDDR4X` idle floor (`Auto / 5472 / 6881 / 7980`), `AdrenoBoost` (`0-3`), and board thermal ceiling (`40-54 °C`).
- **Display & Power (`Дисплей и питание`):** live KCAL v4 presets & RGB/Saturation/Contrast/Value sliders, AC charging bypass (`input_suspend`) for cool gaming on charger, and `BOOT_COMPLETED` auto-apply.
- **Adaptive tablet UI:** left navigation rail in landscape (`>=840dp`) and compact bottom navigation bar in portrait (`<840dp`).

### NabuSuper Control Screenshots

| Overview (Landscape) | Games & Manual Package List |
|---|---|
| ![Overview Landscape](docs/screenshots/overview-landscape.png) | ![Games Landscape](docs/screenshots/games-landscape.png) |

| Display KCAL v4 & Power | Portrait Mode |
|---|---|
| ![Display Landscape](docs/screenshots/display-landscape.png) | ![Overview Portrait](docs/screenshots/overview-portrait.png) |

---

## Verified Benchmarks (Xiaomi Pad 5 `nabu`, HyperOS 3 `OS3.0.304.0`)

All A/B tests were run on the same physical Xiaomi Pad 5 (`nabu`) with **Turnip V32** against untouched stock kernel **`4.14.180-moon-os3`**:

| Benchmark / Game | Metric | Stock (`4.14.180-moon-os3`) | NabuSuper v2.0 | Delta |
|---|---|---:|---:|---:|
| **FlatOut: Ultimate Carnage** (DXVK Vulkan, Timberlands 1) | Average FPS | 45.76 | **52.25** | **+14.2%** |
| **FlatOut: Ultimate Carnage** | Median FPS | 40.05 | **59.95** | **+49.7%** |
| **FlatOut: Ultimate Carnage** | 1% Low FPS | 29.09 | **34.17** | **+17.5%** |
| **FlatOut: Ultimate Carnage** | Jank frames | 31.26% | **14.69%** | **-53.0%** |
| **ReStory** (Unity 3D Workshop) | Average FPS | 26.41 | **27.62** | **+4.6%** |
| **ReStory** (Unity 3D Workshop) | 1% Low FPS | 11.25 | **19.92** | **+77.1%** |
| **ReStory** (Unity 3D Workshop) | Worst frame spike | 124.9 ms | **50.3 ms** | **-59.8%** |
| **GravityMark 1.90** (Vulkan, 1600x900, 100K asteroids) | Score / FPS | 1,179 (7.0 FPS) | **1,259 (7.5 FPS)** | **+6.8%** |
| **CPDT 2.4.0** (1 GB Direct I/O) | Sequential Read | 832.1 MB/s | **1.01 GB/s** (peak 1.41) | **+24.3%** |
| **Native CPU Benchmark** (`nabu_fullbench`) | Single-Thread Prime | 329.6 Mops/s | **355.2 Mops/s** (peak 371.8) | **+7.8%..+10.9%** |
| **RAM STREAM Copy** | Bandwidth | 17.53 GB/s | **18.29 GB/s** | **+4.3%** |
| **RAM Random Latency** | Access Latency | 152.1 ns | **147.3 ns** | **-3.2%** |
| **EROFS Cold Read** | Throughput | 243.4 MB/s | **625.1 MB/s** | **2.57x** |
| **ZRAM Compression** | Ratio (`zstd`) | lz4 (~2.5:1) | **4.78-4.86:1** | **~2x** |

---

## Installation

### Option A: Universal AnyKernel3 (Recommended for HyperOS 3 & AOSP)
1. Download `NabuSuper-Universal-v2.0-AnyKernel3.zip` from [Releases](https://github.com/Tsifrokayf/nabu-super-kernel/releases).
2. Flash in **Horizon Kernel Flasher**, **Franco Kernel Manager**, **TWRP**, or **OrangeFox**.
   - Auto-detects **HyperOS/MIUI** (`4.14.180-NabuSuper-v2.0-HOS3`) vs **AOSP 14-17** (`4.14.357-NabuSuper-v2.0-AOSP`).
   - Automatically installs **NabuSuper Control v2.0** (or queues one-shot install on first boot & copies to `/sdcard/Download/`).
3. Reboot and grant root access to **NabuSuper** in KernelSU / Magisk.
4. *(Optional)* Disable or uninstall old `nabu_perf_optimizer` modules; NabuSuper v2.0 handles everything natively in-kernel.

### Option B: Fastboot `boot.img` (HyperOS 3 `OS3.0.304.0.WNSCNXM` exact match)
```bash
fastboot flash boot_a boot_hos3_4.14.180_NabuSuper_v2.0_OS3.0.304.img
fastboot reboot
adb install -r NabuSuperControl-v2.0.apk
```

---

## Sysfs API (`/sys/kernel/nabu_super/`)

| Node | Mode | Description |
|---|---|---|
| `version` | RO | Engine version (`NabuSuper-v2.0`) |
| `status` | RO | Live key-value state (`STATE`, `PKG`, `PID`, `TOP_TID`, `GFX_TID`, `BOOST`, `ISOLATION`, `RECLAIMED`, `BOARD_MC`, `DDR_FLOOR`) |
| `enabled` | RW | `1` / `0` master switch for Auto Game Mode |
| `core_isolation` | RW | `1` / `0` pin games to CPU 4-7 and exile non-game user apps to CPU 0-2 |
| `top_boost` | RW | `1` / `0` lock Big 2.42 / Prime 2.96 GHz & DDR 7980 during games |
| `bg_reclaim` | RW | `1` / `0` compress idle background apps into ZSTD ZRAM on game launch |
| `reclaim_now` | WO | Write `1` to compress idle background apps immediately |
| `ddr_floor` | RW | Idle LPDDR4X/GPUBW floor in MB/s (`0`..`7980`, default `6881`) |
| `max_board_temp_mc` | RW | Thermal boost ceiling in millidegrees C (`38000`..`56000`, default `48000`) |
| `game_list` | RW | Comma-separated package list forced into Game Mode |

---

## Repository Structure

- `patches/nabu_super_tune.c`: built-in kernel hardware tuner & Auto Game Mode engine.
- `patches/apply_v2_patches.py`: reproducible v2.0 patcher for both `4.14.180` (HOS3) and `4.14.357` (AOSP) source trees.
- `control-app/`: full Java source, vector drawables, manifest, and zero-Gradle `build.sh` for **NabuSuper Control v2.0**.
- `configs/`: exact `hos3_v2.config` and `aosp_v2.config` kernel configurations.
- `anykernel/`: AnyKernel3 flash scripts (`universal`, `hos3`, `aosp`).

## License

Kernel patches are licensed under **GPL-2.0-only**; `NabuSuper Control` app is released under **MIT**.
