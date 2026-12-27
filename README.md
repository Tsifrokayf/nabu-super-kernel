# NabuSuper Kernel v2.0 + NabuSuper Control (Xiaomi Pad 5 / `nabu`)

> **Язык / Language:** **Русский** | [English (README_EN.md)](README_EN.md)

Самодостаточное универсальное ядро повышенной производительности для **Xiaomi Pad 5 (`nabu`, SM8150-AC / Snapdragon 860 / Adreno 640)** с поддержкой **HyperOS 3 / MIUI (Android 13-16)** и **современных AOSP / LineageOS / crDroid (Android 14-17)** в одном автоопределяемом архиве AnyKernel3. В комплект сразу встроены приложение **NabuSuper Control v2.0** и актуальный менеджер **KernelSU** (`KernelSU v3.3.1` для HyperOS 3 и `KernelSU-Next v3.4.2` для AOSP).

В отличие от модульных твиков, **все разгоны железа, пороги шин памяти, настройки планировщика и автоматический игровой режим вшиты напрямую в оба ядра** (`drivers/misc/nabu_super_tune.c` + 13 патчей подсистем). Никаких сторонних модулей оптимизации или фоновых shell-демонов больше не требуется.

---

## Сопутствующие репозитории для Xiaomi Pad 5 (`nabu`)

- **Драйверы GPU Adreno 640 (OpenGL ES 3.2 V@0819 + OpenCL 3.0 + Turnip V32 Vulkan 1.3/1.4):** [Tsifrokayf/nabu-adreno640-drivers](https://github.com/Tsifrokayf/nabu-adreno640-drivers)
- **Hi-Res Аудио (32-bit/384kHz Direct + LDAC 990kbps / aptX Adaptive):** [Tsifrokayf/nabu-hires-audio](https://github.com/Tsifrokayf/nabu-hires-audio)
- **Старый userspace-оптимизатор (полностью заменён встроенным движком NabuSuper v2.0):** [Tsifrokayf/nabu-hardware-oc-optimizer](https://github.com/Tsifrokayf/nabu-hardware-oc-optimizer)

---

## Что вшито напрямую в оба ядра (`v2.0`)

### 1. Встроенный авто-игровой режим и изоляция ядер (`drivers/misc/nabu_super_tune.c`)
Управляется через `/sys/kernel/nabu_super/*` и приложение **NabuSuper Control**:
- **Нулевой расход при выключенном экране:** подписка на `msm_drm_register_client` полностью останавливает опрос при гашении дисплея.
- **Автоопределение игр:** определяет активные `top-app` игры по библиотекам игровых движков (`libunity.so`, `libil2cpp.so`, `libUE4.so`, `libUE5.so`, `libUnreal`, `libgodot`, `libSDL2`, `libdxvk`, `libGravityMark`, `libbox64`, `libfex`, `libwinlator`, `libcocos`) и по ручному списку `/sys/kernel/nabu_super/game_list`.
- **Изоляция игр на мощных ядрах `CPU 4-7` и вынос системы на E-ядра `CPU 0-2`:**
  - Снимает изоляцию `CPU 6-7` через `core_ctl_set_boost(true)` на время игры.
  - Самый тяжёлый поток игры (например, `UnityMain`) жёстко закрепляется на **Prime `CPU 7` (2.96 ГГц, nice `-15`)**.
  - Второй по нагрузке поток (`UnityGfxDeviceWorker` / рендер) закрепляется на **Big `CPU 6` (2.42 ГГц, nice `-12`)**.
  - Остальные рабочие потоки игры (`Job.Worker` и др.) изолируются на **Big `CPU 4-5` (2.42 ГГц, nice `-10`)**, не сваливаясь на медленные E-ядра A55.
  - Все остальные пользовательские приложения (лаунчер, фон, ОС) выносятся на **E-ядра `CPU 0-2`** с корректным пересечением `cpuset_cpus_allowed`.
- **Мгновенное сжатие фона в ZSTD ZRAM (`nabu_reclaim_task_anon`):** при запуске игры сжимает неактивные фоновые процессы (`oom_score_adj >= 200`), освобождая ~230+ МБ ОЗУ и убирая фризы от подкачки.
- **Динамический разгон + термоконтроль (по умолчанию `48 °C`):** удерживает Big `2.42 ГГц`, Prime `2.96 ГГц` и шины `LPDDR4X / GPUBW 7980 MB/s` во время игры; при нагреве платы выше порога безопасно сбрасывает верхний буст до остывания на `3 °C`.
- **Полный авто-возврат:** при закрытии игры или блокировке экрана автоматически возвращает обычные частоты, порог `DDR 6881 MB/s`, `core_ctl` и стандартные cpusets.

### 2. Встроенные разгоны, пороги железа, Root и очистка от мусора
- **Adreno 640 `692 MHz` OC + `150 MHz` idle (`drivers/gpu/msm/adreno.c`):** автоматический инжектор OPP-таблицы (`0x141` для `692 МГц` и `0x30` для `150 МГц`), работает даже поверх стокового `vendor_boot` DTB и не конфликтует с уже пропатченным.
- **KGSL и AdrenoBoost:** `adrenoboost = 2`, `force_no_nap = 1`, `bus_split = 0`, `idle_timer = 150 мс`.
- **Планировщик `schedutil` anti-ping-pong и WALT:** `down_rate_limit_us = 25000 / 35000`, `hispeed_load = 45/35/30` (HOS3), `core_ctl` `min_cpus = 3` (Big) / `1` (Prime), `sched_min_task_util_for_boost = 15`, преднастроенный `sched_lib_name` для Unity/UE/DXVK.
- **Пороги шин памяти (`nabu_devfreq_set_floor`):** применяются при загрузке (`6881 MB/s` DDR/GPUBW, `9155 MB/s` LLCC, `902/1075 МГц` L3) и поднимаются до `7980 MB/s` в играх.
- **UFS 3.1 `300 MHz` (`drivers/scsi/ufs/ufshcd.c`):** отключено агрессивное занижение частоты шины накопителя с сохранением `hibern8_on_idle` для корректной очистки SLC-кэша Samsung WriteBooster.
- **Память и сеть:** ZSTD ZRAM по умолчанию (сжатие `4.78-4.86:1`), `vfs_cache_pressure = 40`, `vm_dirty_ratio = 30`, `page_cluster = 0`, `fq_codel` + `BBR`.
- **Планшетный деблоат и удаление отладки:** вырезаны отсутствующие в Pad 5 телефонные драйверы (вибромотор, выдвижная камера, сканер отпечатков, COM-порт) и тяжёлые профилировщики (`QCOM_KGSL_GPU_WORK_PERIOD`, `QCOM_KGSL_A640_CTX_PROFILE_TEST`, `MIUI_ZRAM_MEMORY_TRACKING`, `DEBUG_LIST`).
- **Актуальный Root + SUSFS + фикс 3D:**
  - **HyperOS 3 (`4.14.180`):** встроен **BakaSU (`35262 / UAPI 5`) + SUSFS v2.3.0** с фиксом `umount_modules = false` для стабильной работы 3D-драйверов Turnip/Adreno v819. Полная совместимость с официальным **KernelSU v3.3.1 (`32680-5`)** (все вкладки `Главная / Суперюзеры / Модули / Настройки` и `ksud 3.3.1`). *Не обновляйте менеджер на v3.3.2 (UAPI 7), используйте встроенный v3.3.1.*
  - **AOSP (`4.14.357`):** встроен **KernelSU-Next v3.3.0 (`33476`) + SUSFS v2.3.0** с фиксом `/vendor/lib*` для 3D/Turnip. Совместим с **KernelSU-Next v3.4.2**.
- **Калибровка дисплея HWC / KCAL:** аппаратная 4x4-матрица Qualcomm SDM DSPP PCC в реальном времени (`SurfaceFlinger 1015`, 0% нагрузки на GPU, сохраняется при сне/пробуждении) + узлы `kcal_*`.

---

## Приложение-компаньон: NabuSuper Control (`v2.0`)

Лёгкое (`65 КБ`) нативное Android-приложение без сторонних библиотек, встроенное прямо в каждый AnyKernel3-архив (ставится автоматически вместе с актуальным менеджером KernelSU):
- **Обзор:** живой статус игрового режима (`Ожидание` / активная игра `PID`, `TOP_TID -> CPU 7`, `GFX_TID -> CPU 6`), телеметрия CPU/GPU/LPDDR4X/GPUBW/ZSTD/платы/батареи, кнопка мгновенного сжатия фона в ZSTD.
- **Игры:** поиск по всем установленным приложениям с реальными иконками, добавление любых приложений в `/sys/kernel/nabu_super/game_list` в один клик (если автоопределение пропустило редкую игру), плюс ручной ввод имени пакета.
- **Режим игры:** переключатели авто-режима, изоляции ядер `4-7`, буста кластеров, ZSTD-сжатия, выбор порога `LPDDR4X`, уровня `AdrenoBoost` и температурного предела платы (`40-54 °C`).
- **Видео (4K Эко):** аппаратный профиль экономичного просмотра видео до 4K60 HDR на Qualcomm Venus VPU (`VP9 4K139`, `HEVC 4K10 HDR`, `H.264 4K120`) с живым ваттметром (`Вт / мА`), переключением частоты экрана (`60 Гц` / `Авто 60-120` / `120 Гц`), ограничением пиков CPU/GPU и снятием порога `DDR 6881` на время просмотра, быстрыми цветовыми видеопресетами (`Кино D65`, `HDR Яркий`, `Ночной`) и автонастройкой Chromium-браузеров (`Яндекс Браузер`, `Chrome`, `Brave`, `Kiwi`, `Vivaldi`) на `4K HW Эко` (7 проверенных флагов `zero-copy`, `gpu-rasterization`, `ignore-gpu-blocklist`, `QUIC`, `ParallelDownloading`, `ThrottleMainFrameTo60Hz`).
- **Дисплей и питание:** аппаратная калибровка цвета HWC/PCC в реальном времени (пресеты и 6 ползунков R/G/B/Насыщенность/Контраст/Яркость матрицы), обход зарядки от сети (`input_suspend`) для холодных игровых сессий от адаптера и автоприменение настроек при загрузке (`BootReceiver`).
- **Адаптивный интерфейс:** боковая панель навигации из 5 вкладок в альбомной ориентации (`>=840dp`) и нижняя панель в портретной (`<840dp`). Чтение базовых датчиков доступно сразу; кнопка **«Открыть KernelSU»** на баннере позволяет выдать root для записи настроек за 1 клик.

### Скриншоты NabuSuper Control

| Обзор (альбомная) | Игры и ручной список |
|---|---|
| ![Обзор](docs/screenshots/overview-landscape.png) | ![Игры](docs/screenshots/games-landscape.png) |

| Видео и 4K Эко | Дисплей HWC и питание |
|---|---|
| ![Видео](docs/screenshots/video-landscape.png) | ![Дисплей](docs/screenshots/display-landscape.png) |

| Портретный режим (Обзор) | Портретный режим (Видео) |
|---|---|
| ![Портрет Обзор](docs/screenshots/overview-portrait.png) | ![Портрет Видео](docs/screenshots/video-portrait.png) |

---

## Проверенные A/B бенчмарки (Xiaomi Pad 5 `nabu`, HyperOS 3 `OS3.0.304.0`)

Все тесты выполнены на одном физическом планшете Xiaomi Pad 5 (`nabu`) с драйвером **Turnip V32** в сравнении со стоковым ядром **`4.14.180-moon-os3`**:

| Тест / Игра | Метрика | Сток (`4.14.180-moon-os3`) | NabuSuper v2.0 | Прирост |
|---|---|---:|---:|---:|
| **FlatOut: Ultimate Carnage** (DXVK Vulkan, Timberlands 1) | Средний FPS | 45.76 | **52.25** | **+14.2%** |
| **FlatOut: Ultimate Carnage** | Медианный FPS | 40.05 | **59.95** | **+49.7%** |
| **FlatOut: Ultimate Carnage** | 1% Low FPS | 29.09 | **34.17** | **+17.5%** |
| **FlatOut: Ultimate Carnage** | Фризы (Jank) | 31.26% | **14.69%** | **-53.0%** |
| **ReStory** (Unity 3D Workshop) | Средний FPS | 26.41 | **27.62** | **+4.6%** |
| **ReStory** (Unity 3D Workshop) | 1% Low FPS | 11.25 | **19.92** | **+77.1%** |
| **ReStory** (Unity 3D Workshop) | Худший фриз (Max frame) | 124.9 мс | **50.3 мс** | **-59.8%** |
| **GravityMark 1.90** (Vulkan, 1600x900, 100K астероидов) | Очки / FPS | 1,179 (7.0 FPS) | **1,259 (7.5 FPS)** | **+6.8%** |
| **CPDT 2.4.0** (1 ГБ Direct I/O) | Посл. чтение | 832.1 МБ/с | **1.01 ГБ/с** (пик 1.41) | **+24.3%** |
| **CPU Benchmark** (`nabu_fullbench`) | 1 поток (Prime) | 329.6 Mops/s | **355.2 Mops/s** (пик 371.8) | **+7.8%..+10.9%** |
| **RAM STREAM Copy** | Пропускная способность | 17.53 ГБ/с | **18.29 ГБ/с** | **+4.3%** |
| **RAM Random Latency** | Задержка доступа | 152.1 нс | **147.3 нс** | **-3.2%** |
| **EROFS Cold Read** | Скорость чтения | 243.4 МБ/с | **625.1 МБ/с** | **2.57x** |
| **ZRAM (zstd)** | Коэффициент сжатия | lz4 (~2.5:1) | **4.78-4.86:1** | **~2x** |

---

## Установка

### Вариант A: Универсальный AnyKernel3 (рекомендуется для HyperOS 3 и AOSP)
1. Скачайте `NabuSuper-Universal-v2.0-AnyKernel3.zip` в разделе [Releases](https://github.com/Tsifrokayf/nabu-super-kernel/releases).
2. Прошейте через **Horizon Kernel Flasher**, **Franco Kernel Manager**, **TWRP** или **OrangeFox**:
   - Установщик сам определит прошивку (**HyperOS/MIUI** -> `4.14.180-HOS3` с `BakaSU 35262 UAPI 5`, **AOSP 14-17** -> `4.14.357-AOSP` с `KernelSU-Next`).
   - Автоматически установит **NabuSuper Control v2.0** и совместимый **KernelSU Manager** (`KernelSU v3.3.1` для HyperOS или `KernelSU-Next v3.4.2` для AOSP), а также продублирует APK в `/sdcard/Download/`.
3. Перезагрузите планшет.
   - *Важно:* если раньше стоял старый неофициальный `KernelSU v1.0.5-legacy (Rissu)` или `v3.3.2`, удалите его и поставьте официальный `KernelSU_v3.3.1_32680-release.apk` из `/sdcard/Download/` (все модули в `/data/adb/modules` и настройки сохранятся). Не обновляйте менеджер на v3.3.2 (`UAPI 7`).
4. Откройте **KernelSU** -> **Суперпользователь** и выдайте root-доступ приложению **NabuSuper** (1 переключатель).
5. *(Опционально)* Отключите или удалите старый модуль `nabu_perf_optimizer` - в `NabuSuper v2.0` всё уже встроено в ядро.

### Вариант B: Прямая прошивка `boot.img` через Fastboot (HyperOS 3 `OS3.0.304.0.WNSCNXM`)
```bash
fastboot flash boot_a boot_hos3_4.14.180_NabuSuper_v2.0_OS3.0.304.img
fastboot reboot
adb install -r NabuSuperControl-v2.0.apk
adb install -r KernelSU_v3.3.1_32680-release.apk
```

---

## Интерфейс Sysfs (`/sys/kernel/nabu_super/`)

| Узел | Доступ | Описание |
|---|---|---|
| `version` | RO | Версия встроенного движка (`NabuSuper-v2.0`) |
| `status` | RO | Живое состояние (`STATE`, `PKG`, `PID`, `TOP_TID`, `GFX_TID`, `BOOST`, `ISOLATION`, `RECLAIMED`, `BOARD_MC`, `DDR_FLOOR`) |
| `enabled` | RW | `1` / `0` - включение авто-игрового режима |
| `core_isolation` | RW | `1` / `0` - изоляция игр на CPU 4-7 и вынос фона на CPU 0-2 |
| `top_boost` | RW | `1` / `0` - удержание Big 2.42 / Prime 2.96 ГГц и DDR 7980 в играх |
| `bg_reclaim` | RW | `1` / `0` - сжатие фоновых приложений в ZSTD ZRAM при старте игры |
| `reclaim_now` | WO | Запись `1` мгновенно сжимает неактивный фон в ZSTD |
| `ddr_floor` | RW | Порог шины LPDDR4X/GPUBW вне игр в МБ/с (`0`..`7980`, по умолчанию `6881`) |
| `max_board_temp_mc` | RW | Температурный предел платы в м°C (`38000`..`56000`, по умолчанию `48000`) |
| `game_list` | RW | Список пакетов через запятую для принудительного игрового режима |

---

## Структура репозитория

- `patches/nabu_super_tune.c`: встроенный драйвер аппаратного тюнинга и авто-игрового режима.
- `patches/apply_v2_patches.py`: скрипт воспроизводимого патчинга для веток `4.14.180` (HOS3) и `4.14.357` (AOSP).
- `control-app/`: полный исходный код Java, векторные иконки, манифест и скрипт сборки `build.sh` без Gradle для **NabuSuper Control v2.0**.
- `configs/`: точные конфигурации ядра `hos3_v2.config` и `aosp_v2.config`.
- `anykernel/`: скрипты прошивки AnyKernel3 (`universal`, `hos3`, `aosp`).

## Лицензия

Патчи ядра распространяются под лицензией **GPL-2.0-only**, приложение **NabuSuper Control** под лицензией **MIT**.
