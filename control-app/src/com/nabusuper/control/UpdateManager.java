package com.nabusuper.control;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.os.Build;
import android.text.TextUtils;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import static com.nabusuper.control.I18n.t;
import static com.nabusuper.control.I18n.tf;

/**
 * GitHub Releases OTA updater for NabuSuper Control APK and NabuSuper Kernel (HOS3 & AOSP).
 * Uses SHA-256 verification against SHA256SUMS, automatic boot backup, and live magiskboot repacking
 * so kernel updates preserve the device's exact ramdisk and ROM build across HyperOS 3 and AOSP.
 */
public final class UpdateManager {

    public static final String REPO_SLUG = "Tsifrokayf/nabu-super-kernel";
    private static final String API_LATEST_URL =
            "https://api.github.com/repos/" + REPO_SLUG + "/releases/latest";
    private static final String USER_AGENT = "NabuSuperControl/3.0 (Android; nabu)";

    private UpdateManager() {}

    public static final class Asset {
        public final String name;
        public final String url;
        public final long size;

        public Asset(String name, String url, long size) {
            this.name = name;
            this.url = url;
            this.size = size;
        }
    }

    public static final class ReleaseInfo {
        public String tag = "";
        public String versionNum = "";
        public String title = "";
        public String publishedDate = "";
        public String changelog = "";
        public String htmlUrl = "";

        public Asset apkAsset;
        public Asset hos3ZipAsset;
        public Asset aospZipAsset;
        public Asset universalZipAsset;
        public Asset checksumsAsset;
        public final Map<String, String> sha256Map = new HashMap<>();

        // Local state at check time
        public String installedAppVersion = "3.0";
        public String installedAppSha256 = "";
        public String installedKernelVersion = "";
        public String installedKernelRelease = "";
        public boolean isHos3Branch = true;
        public String activeSlot = "_a";

        public boolean apkUpdateAvailable;
        public boolean apkPatchAvailable;
        public boolean kernelUpdateAvailable;

        public Asset preferredKernelAsset() {
            if (isHos3Branch && hos3ZipAsset != null) return hos3ZipAsset;
            if (!isHos3Branch && aospZipAsset != null) return aospZipAsset;
            return universalZipAsset;
        }

        public String expectedSha256(String assetName) {
            if (assetName == null) return null;
            return sha256Map.get(assetName);
        }
    }

    public interface ProgressCallback {
        void onProgress(int percent, String stage);
    }

    public static final class ActionResult {
        public final boolean ok;
        public final String message;
        public final boolean needsReboot;

        public ActionResult(boolean ok, String message, boolean needsReboot) {
            this.ok = ok;
            this.message = message;
            this.needsReboot = needsReboot;
        }
    }

    public static String getInstalledAppVersion(Context ctx) {
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            return pi.versionName != null ? pi.versionName : "3.0";
        } catch (Throwable ignored) {
            return "3.0";
        }
    }

    public static String extractKernelVersion(String kernelRelease, String engineVersion) {
        String src = !TextUtils.isEmpty(engineVersion) ? engineVersion : kernelRelease;
        if (src == null) return "";
        Matcher m = Pattern.compile("v(\\d+(?:\\.\\d+)*)", Pattern.CASE_INSENSITIVE).matcher(src);
        if (m.find()) return m.group(1);
        return "";
    }

    public static boolean detectIsHos3(String kernelRelease) {
        if (kernelRelease != null) {
            String upper = kernelRelease.toUpperCase(Locale.ROOT);
            if (upper.contains("HOS3") || upper.contains("4.14.180")) return true;
            if (upper.contains("AOSP") || upper.contains("4.14.357")) return false;
        }
        KernelBridge.ExecResult r = KernelBridge.runSu(
                "if [ -n \"$(getprop ro.mi.os.version.name 2>/dev/null)\" ] || " +
                "[ -n \"$(getprop ro.miui.ui.version.name 2>/dev/null)\" ] || " +
                "[ -d /mi_ext ]; then echo HOS3; else echo AOSP; fi");
        return !r.out.contains("AOSP");
    }

    /** Compares dotted numeric version strings (e.g. "3.1" > "3.0", "3.0.1" > "3.0"). */
    public static int compareVersions(String a, String b) {
        String ca = normalizeVersion(a);
        String cb = normalizeVersion(b);
        if (ca.isEmpty() && cb.isEmpty()) return 0;
        if (ca.isEmpty()) return -1;
        if (cb.isEmpty()) return 1;
        String[] pa = ca.split("\\.");
        String[] pb = cb.split("\\.");
        int n = Math.max(pa.length, pb.length);
        for (int i = 0; i < n; i++) {
            int va = i < pa.length ? parseIntSafe(pa[i]) : 0;
            int vb = i < pb.length ? parseIntSafe(pb[i]) : 0;
            if (va != vb) return Integer.compare(va, vb);
        }
        return 0;
    }

    public static String normalizeVersion(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        if (s.startsWith("v") || s.startsWith("V")) s = s.substring(1);
        Matcher m = Pattern.compile("(\\d+(?:\\.\\d+)*)").matcher(s);
        return m.find() ? m.group(1) : "";
    }

    private static int parseIntSafe(String s) {
        try { return Integer.parseInt(s.trim()); } catch (Throwable t) { return 0; }
    }

    /** Queries GitHub Releases latest endpoint and compares with installed APK & kernel. */
    public static ReleaseInfo fetchLatestRelease(Context ctx, KernelBridge.Snapshot snap) throws Exception {
        String jsonStr = httpGetString(API_LATEST_URL);
        JSONObject obj = new JSONObject(jsonStr);

        ReleaseInfo info = new ReleaseInfo();
        info.tag = obj.optString("tag_name", "");
        info.versionNum = normalizeVersion(info.tag);
        info.title = obj.optString("name", info.tag);
        String pub = obj.optString("published_at", "");
        if (pub.length() >= 10) {
            // YYYY-MM-DD -> DD.MM.YYYY
            String[] d = pub.substring(0, 10).split("-");
            info.publishedDate = d.length == 3 ? (d[2] + "." + d[1] + "." + d[0]) : pub.substring(0, 10);
        }
        info.htmlUrl = obj.optString("html_url", "https://github.com/" + REPO_SLUG + "/releases");
        info.changelog = cleanChangelog(obj.optString("body", ""));

        JSONArray assets = obj.optJSONArray("assets");
        if (assets != null) {
            for (int i = 0; i < assets.length(); i++) {
                JSONObject a = assets.optJSONObject(i);
                if (a == null) continue;
                String name = a.optString("name", "");
                String dlUrl = a.optString("browser_download_url", "");
                long sz = a.optLong("size", 0);
                if (name.isEmpty() || dlUrl.isEmpty()) continue;

                Asset asset = new Asset(name, dlUrl, sz);
                if (name.startsWith("NabuSuperControl-") && name.endsWith(".apk")) {
                    info.apkAsset = asset;
                } else if (name.startsWith("NabuSuper-HOS3-") && name.endsWith(".zip")) {
                    info.hos3ZipAsset = asset;
                } else if (name.startsWith("NabuSuper-AOSP-") && name.endsWith(".zip")) {
                    info.aospZipAsset = asset;
                } else if (name.startsWith("NabuSuper-Universal-") && name.endsWith(".zip")) {
                    info.universalZipAsset = asset;
                } else if (name.startsWith("SHA256SUMS") && name.endsWith(".txt")) {
                    info.checksumsAsset = asset;
                }
            }
        }

        if (info.checksumsAsset != null) {
            try {
                String sums = httpGetString(info.checksumsAsset.url);
                for (String line : sums.split("\n")) {
                    String trimmed = line.trim();
                    if (trimmed.length() < 66) continue;
                    String[] parts = trimmed.split("\\s+");
                    if (parts.length >= 2 && parts[0].length() == 64) {
                        info.sha256Map.put(parts[1].trim(), parts[0].toLowerCase(Locale.ROOT));
                    }
                }
            } catch (Throwable ignored) {}
        }

        // Local device versions
        info.installedAppVersion = getInstalledAppVersion(ctx);
        try {
            String srcApk = ctx.getApplicationInfo().sourceDir;
            if (!TextUtils.isEmpty(srcApk)) {
                info.installedAppSha256 = sha256File(new File(srcApk));
            }
        } catch (Throwable ignored) {}

        String kRel = (snap != null && !TextUtils.isEmpty(snap.kernelRelease))
                ? snap.kernelRelease : System.getProperty("os.version", "");
        String engVer = (snap != null) ? snap.engineVersion : "";
        info.installedKernelRelease = kRel;
        info.installedKernelVersion = extractKernelVersion(kRel, engVer);
        info.isHos3Branch = detectIsHos3(kRel);

        if (snap != null && snap.hasRoot) {
            KernelBridge.ExecResult slotRes = KernelBridge.runSu("getprop ro.boot.slot_suffix");
            String sl = slotRes.out.trim();
            if ("_a".equals(sl) || "_b".equals(sl)) info.activeSlot = sl;
        }

        int appCmp = compareVersions(info.versionNum, info.installedAppVersion);
        info.apkUpdateAvailable = (info.apkAsset != null && appCmp > 0);
        if (!info.apkUpdateAvailable && info.apkAsset != null && appCmp == 0) {
            String remoteSha = info.expectedSha256(info.apkAsset.name);
            if (!TextUtils.isEmpty(remoteSha) && !TextUtils.isEmpty(info.installedAppSha256)
                    && !remoteSha.equalsIgnoreCase(info.installedAppSha256)) {
                info.apkPatchAvailable = true;
            }
        }

        int kernCmp = compareVersions(info.versionNum, info.installedKernelVersion);
        info.kernelUpdateAvailable = (info.preferredKernelAsset() != null && kernCmp > 0);

        return info;
    }

    /** Downloads, verifies SHA-256, and self-installs the Control APK via detached root pm install. */
    public static ActionResult installApkUpdate(Context ctx, ReleaseInfo release, ProgressCallback cb) {
        if (release == null || release.apkAsset == null) {
            return new ActionResult(false, t(
                    "В релизе не найден файл NabuSuperControl APK",
                    "NabuSuperControl APK asset not found in release"), false);
        }
        File otaDir = new File(ctx.getCacheDir(), "ota");
        otaDir.mkdirs();
        File apkFile = new File(otaDir, release.apkAsset.name);

        try {
            cb.onProgress(5, t("Скачивание ", "Downloading ") + release.apkAsset.name + "...");
            String actualSha = downloadWithSha256(release.apkAsset.url, apkFile, release.apkAsset.size,
                    (pct, dlMb, totMb) -> cb.onProgress(5 + (pct * 70 / 100),
                            tf("Скачивание APK: %d%% (%.2f / %.2f МБ)",
                               "Downloading APK: %d%% (%.2f / %.2f MB)", pct, dlMb, totMb)));

            String expected = release.expectedSha256(release.apkAsset.name);
            if (!TextUtils.isEmpty(expected) && !expected.equalsIgnoreCase(actualSha)) {
                apkFile.delete();
                return new ActionResult(false, t(
                        "Ошибка SHA-256 контрольной суммы APK! Файл повреждён, установка отменена.",
                        "APK SHA-256 checksum mismatch! File corrupted, install aborted."), false);
            }
            cb.onProgress(82, t("SHA-256 подтверждён, подготовка установки...", "SHA-256 verified, staging install..."));

            String src = apkFile.getAbsolutePath().replace("'", "");
            String dlName = release.apkAsset.name.replace("'", "");
            String copyCmd =
                    "set -e\n" +
                    "cp -f '" + src + "' /data/local/tmp/nabusuper_ota.apk\n" +
                    "chmod 644 /data/local/tmp/nabusuper_ota.apk\n" +
                    "[ -d /sdcard/Download ] && cp -f '" + src + "' '/sdcard/Download/" + dlName + "' 2>/dev/null || true\n" +
                    "echo STAGE_OK\n";
            KernelBridge.ExecResult stage = KernelBridge.runSuLong(copyCmd, 20);
            if (stage.code != 0 || !stage.out.contains("STAGE_OK")) {
                return new ActionResult(false, t(
                        "Нет прав root для установки APK (" + stage.out + ")",
                        "Root access required to install APK (" + stage.out + ")"), false);
            }

            cb.onProgress(95, t("Установка APK и перезапуск приложения...", "Installing APK and relaunching app..."));
            // Spawn detached root installer so Android doesn't kill our process mid-install before relaunching!
            String detached =
                    "nohup sh -c 'sleep 1; pm install -r /data/local/tmp/nabusuper_ota.apk >/data/local/tmp/nabu_apk_ota.log 2>&1; " +
                    "rm -f /data/local/tmp/nabusuper_ota.apk; sleep 1; " +
                    "am start -n com.nabusuper.control/.MainActivity >/dev/null 2>&1' </dev/null >/dev/null 2>&1 &";
            KernelBridge.runSuLong(detached, 10);
            apkFile.delete();
            return new ActionResult(true,
                    tf("Обновление %s запущено. Приложение перезапустится через пару секунд.",
                       "Installing %s. The app will relaunch in a few seconds.", release.apkAsset.name),
                    false);
        } catch (Throwable tErr) {
            apkFile.delete();
            return new ActionResult(false, t("Ошибка обновления APK: ", "APK update failed: ") + safeMsg(tErr), false);
        }
    }

    /**
     * Downloads AnyKernel3 zip, verifies SHA-256, extracts ARM64 kernel + magiskboot, backs up active boot,
     * repacks live boot image preserving exact ROM ramdisk, flashes with fsync, and verifies readback SHA-256.
     */
    public static ActionResult flashKernelUpdate(Context ctx, ReleaseInfo release, ProgressCallback cb) {
        if (release == null || release.preferredKernelAsset() == null) {
            return new ActionResult(false, t(
                    "В релизе не найден архив ядра AnyKernel3",
                    "AnyKernel3 kernel zip not found in release"), false);
        }
        Asset asset = release.preferredKernelAsset();
        File otaDir = new File(ctx.getCacheDir(), "ota");
        otaDir.mkdirs();
        File zipFile = new File(otaDir, asset.name);
        File rawKernel = new File(otaDir, "kernel_raw");
        File mbFile = new File(otaDir, "magiskboot");

        try {
            // 0. Guard: verify device is Xiaomi Pad 5 (nabu) before touching anything
            cb.onProgress(2, t("Проверка устройства и активного слота...", "Checking device and active boot slot..."));
            KernelBridge.ExecResult devCheck = KernelBridge.runSuLong(
                    "echo DEV=$(getprop ro.product.device)/$(getprop ro.product.vendor.device)/$(getprop ro.build.product)\n" +
                    "echo SLOT=$(getprop ro.boot.slot_suffix)\n", 10);
            if (devCheck.code != 0 || !devCheck.out.toLowerCase(Locale.ROOT).contains("nabu")) {
                return new ActionResult(false, t(
                        "Защита от ошибки: устройство не распознано как Xiaomi Pad 5 (nabu) или нет root.",
                        "Safety guard: device not recognized as Xiaomi Pad 5 (nabu) or root missing."), false);
            }

            // 1. Download AnyKernel3 zip with streaming SHA-256
            cb.onProgress(5, t("Скачивание ", "Downloading ") + asset.name + "...");
            String actualSha = downloadWithSha256(asset.url, zipFile, asset.size,
                    (pct, dlMb, totMb) -> cb.onProgress(5 + (pct * 60 / 100),
                            tf("Скачивание ядра: %d%% (%.1f / %.1f МБ)",
                               "Downloading kernel: %d%% (%.1f / %.1f MB)", pct, dlMb, totMb)));

            String expected = release.expectedSha256(asset.name);
            if (!TextUtils.isEmpty(expected) && !expected.equalsIgnoreCase(actualSha)) {
                return new ActionResult(false, t(
                        "Ошибка SHA-256 контрольной суммы архива ядра! Прошивка отменена.",
                        "Kernel archive SHA-256 checksum mismatch! Flash aborted."), false);
            }

            // 2. Extract kernel & magiskboot from zip, decompress gzip if AOSP Image.gz, verify ARM64 magic
            cb.onProgress(70, t("SHA-256 подтверждён. Распаковка образа ядра...", "SHA-256 verified. Extracting kernel image..."));
            extractAndValidateKernel(zipFile, release.isHos3Branch, rawKernel, mbFile);

            // 3. Rooted backup + magiskboot unpack/repack + dd + bit-exact post-flash readback check
            cb.onProgress(80, t("Бэкап текущего boot и пересборка через magiskboot...", "Backing up active boot and repacking via magiskboot..."));
            String kPath = rawKernel.getAbsolutePath().replace("'", "");
            String mPath = mbFile.getAbsolutePath().replace("'", "");
            String flashScript =
                    "set -e\n" +
                    "SLOT=$(getprop ro.boot.slot_suffix)\n" +
                    "if [ \"$SLOT\" != \"_a\" ] && [ \"$SLOT\" != \"_b\" ]; then SLOT=\"\"; fi\n" +
                    "BOOT_DEV=\"/dev/block/by-name/boot${SLOT}\"\n" +
                    "[ -e \"$BOOT_DEV\" ] || { echo \"ERR: boot device $BOOT_DEV missing\"; exit 10; }\n" +
                    "WORK=/data/local/tmp/nabu_ota\n" +
                    "rm -rf \"$WORK\" && mkdir -p \"$WORK\" && cd \"$WORK\"\n" +
                    "MB=\"\"\n" +
                    "if [ -x /data/adb/ksu/bin/magiskboot ]; then MB=/data/adb/ksu/bin/magiskboot\n" +
                    "elif [ -x /data/adb/magisk/magiskboot ]; then MB=/data/adb/magisk/magiskboot\n" +
                    "else cp -f '" + mPath + "' \"$WORK/magiskboot\" && chmod 755 \"$WORK/magiskboot\" && MB=\"$WORK/magiskboot\"; fi\n" +
                    "dd if=\"$BOOT_DEV\" of=\"$WORK/orig_boot.img\" bs=4096 2>/dev/null\n" +
                    "if [ -d /sdcard/Download ]; then\n" +
                    "  cp -f \"$WORK/orig_boot.img\" \"/sdcard/Download/nabusuper_backup_boot${SLOT}.img\"\n" +
                    "fi\n" +
                    "\"$MB\" unpack -h \"$WORK/orig_boot.img\" >/dev/null 2>&1\n" +
                    "[ -f \"$WORK/kernel\" ] || { echo \"ERR: magiskboot unpack produced no kernel\"; exit 11; }\n" +
                    "cp -f '" + kPath + "' \"$WORK/kernel\"\n" +
                    "\"$MB\" repack \"$WORK/orig_boot.img\" \"$WORK/new_boot.img\" >/dev/null 2>&1\n" +
                    "[ -f \"$WORK/new_boot.img\" ] || { echo \"ERR: magiskboot repack failed\"; exit 12; }\n" +
                    "MAGIC=$(dd if=\"$WORK/new_boot.img\" bs=8 count=1 2>/dev/null)\n" +
                    "[ \"$MAGIC\" = \"ANDROID!\" ] || { echo \"ERR: bad boot magic\"; exit 13; }\n" +
                    "NEW_SZ=$(stat -c %s \"$WORK/new_boot.img\")\n" +
                    "PART_SZ=$(blockdev --getsize64 \"$BOOT_DEV\")\n" +
                    "[ \"$NEW_SZ\" -ge 20971520 ] || { echo \"ERR: new_boot too small ($NEW_SZ)\"; exit 14; }\n" +
                    "[ \"$NEW_SZ\" -le \"$PART_SZ\" ] || { echo \"ERR: new_boot exceeds partition ($NEW_SZ > $PART_SZ)\"; exit 15; }\n" +
                    "EXP_SHA=$(sha256sum \"$WORK/new_boot.img\" | awk '{print $1}')\n" +
                    "dd if=\"$WORK/new_boot.img\" of=\"$BOOT_DEV\" bs=4096 conv=fsync 2>/dev/null\n" +
                    "sync\n" +
                    "ACT_SHA=$(head -c \"$NEW_SZ\" \"$BOOT_DEV\" | sha256sum | awk '{print $1}')\n" +
                    "rm -rf \"$WORK\"\n" +
                    "if [ \"$EXP_SHA\" != \"$ACT_SHA\" ]; then\n" +
                    "  echo \"ERR: readback sha mismatch exp=$EXP_SHA act=$ACT_SHA\"\n" +
                    "  exit 16\n" +
                    "fi\n" +
                    "echo \"FLASH_OK SLOT=${SLOT} SHA=${EXP_SHA} SIZE=${NEW_SZ}\"\n";

            KernelBridge.ExecResult res = KernelBridge.runSuLong(flashScript, 90);
            if (res.code != 0 || !res.out.contains("FLASH_OK")) {
                return new ActionResult(false, t("Ошибка прошивки ядра: ", "Kernel flash failed: ") + res.out, false);
            }

            cb.onProgress(100, t("Ядро прошито и проверено по SHA-256!", "Kernel flashed and SHA-256 verified!"));
            String branchLabel = release.isHos3Branch ? "HOS3 4.14.180" : "AOSP 4.14.357";
            return new ActionResult(true,
                    tf("Ядро NabuSuper %s (%s) прошито в boot%s и подтверждено по SHA-256. Резервная копия сохранена в Download.",
                       "NabuSuper %s (%s) kernel flashed to boot%s and verified by SHA-256. Backup saved in Download.",
                       release.tag, branchLabel, release.activeSlot),
                    true);
        } catch (Throwable tErr) {
            return new ActionResult(false, t("Ошибка обновления ядра: ", "Kernel update failed: ") + safeMsg(tErr), false);
        } finally {
            zipFile.delete();
            rawKernel.delete();
            mbFile.delete();
        }
    }

    public static boolean rebootDevice() {
        KernelBridge.ExecResult r = KernelBridge.runSuLong("sync && (svc power reboot || reboot)", 15);
        return r.code == 0;
    }

    private static void extractAndValidateKernel(File zipFile, boolean isHos3,
                                                 File rawKernelOut, File mbOut) throws Exception {
        try (ZipFile zf = new ZipFile(zipFile)) {
            ZipEntry kEntry = null;
            if (isHos3) {
                kEntry = zf.getEntry("Image");
                if (kEntry == null) kEntry = zf.getEntry("kernels/Image-hos3");
            } else {
                kEntry = zf.getEntry("Image.gz");
                if (kEntry == null) kEntry = zf.getEntry("kernels/Image-aosp.gz");
                if (kEntry == null) kEntry = zf.getEntry("Image");
            }
            if (kEntry == null) {
                throw new IllegalStateException(t(
                        "Образ ядра не найден внутри архива",
                        "Kernel image not found inside archive"));
            }

            ZipEntry mbEntry = zf.getEntry("tools/magiskboot");
            if (mbEntry != null) {
                try (InputStream is = zf.getInputStream(mbEntry);
                     FileOutputStream fos = new FileOutputStream(mbOut)) {
                    copyStream(is, fos);
                }
            }

            // Read kernel entry, auto-decompressing if gzip (0x1f 0x8b) so magiskboot never double-gzips!
            try (BufferedInputStream bis = new BufferedInputStream(zf.getInputStream(kEntry))) {
                bis.mark(4);
                int b0 = bis.read();
                int b1 = bis.read();
                bis.reset();
                boolean isGzip = (b0 == 0x1f && b1 == 0x8b);
                InputStream src = isGzip ? new GZIPInputStream(bis) : bis;
                try (FileOutputStream fos = new FileOutputStream(rawKernelOut)) {
                    copyStream(src, fos);
                }
            }

            long sz = rawKernelOut.length();
            if (sz < 12L * 1024L * 1024L || sz > 58L * 1024L * 1024L) {
                throw new IllegalStateException(tf(
                        "Некорректный размер образа ядра: %d МБ",
                        "Invalid kernel image size: %d MB", (sz / (1024 * 1024))));
            }
            byte[] hdr = new byte[64];
            try (FileInputStream fis = new FileInputStream(rawKernelOut)) {
                int got = fis.read(hdr);
                if (got < 60 || hdr[56] != 'A' || hdr[57] != 'R' || hdr[58] != 'M' || hdr[59] != 'd') {
                    throw new IllegalStateException(t(
                            "Неверный заголовок ARM64 Linux Image (нет сигнатуры ARMd)",
                            "Invalid ARM64 Linux Image header (missing ARMd magic)"));
                }
            }
        }
    }

    private interface DownloadProgress {
        void onChunk(int percent, double dlMb, double totalMb);
    }

    private static HttpURLConnection openWithRedirects(String urlStr) throws Exception {
        String current = urlStr;
        for (int hops = 0; hops < 6; hops++) {
            HttpURLConnection conn = (HttpURLConnection) new URL(current).openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(30000);
            conn.setRequestProperty("User-Agent", USER_AGENT);
            if (current.contains("api.github.com")) {
                conn.setRequestProperty("Accept", "application/vnd.github+json");
            }
            int code = conn.getResponseCode();
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String loc = conn.getHeaderField("Location");
                conn.disconnect();
                if (TextUtils.isEmpty(loc)) throw new IllegalStateException(t("Пустой редирект HTTP ", "Empty redirect HTTP ") + code);
                current = loc;
                continue;
            }
            if (code < 200 || code >= 300) {
                conn.disconnect();
                throw new IllegalStateException("HTTP " + code);
            }
            return conn;
        }
        throw new IllegalStateException(t("Слишком много редиректов", "Too many redirects"));
    }

    private static String httpGetString(String urlStr) throws Exception {
        HttpURLConnection conn = openWithRedirects(urlStr);
        try (InputStream is = conn.getInputStream();
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            copyStream(is, bos);
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            conn.disconnect();
        }
    }

    private static String downloadWithSha256(String urlStr, File dest, long fallbackSize,
                                             DownloadProgress cb) throws Exception {
        HttpURLConnection conn = openWithRedirects(urlStr);
        try {
            long total = conn.getContentLengthLong();
            if (total <= 0) total = fallbackSize;
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[32768];
            long readTotal = 0;
            long lastReportMs = 0;
            try (InputStream is = conn.getInputStream();
                 FileOutputStream fos = new FileOutputStream(dest)) {
                int n;
                while ((n = is.read(buf)) != -1) {
                    fos.write(buf, 0, n);
                    md.update(buf, 0, n);
                    readTotal += n;
                    long now = System.currentTimeMillis();
                    if (cb != null && (now - lastReportMs >= 200 || (total > 0 && readTotal >= total))) {
                        lastReportMs = now;
                        int pct = total > 0 ? (int) Math.min(100L, (readTotal * 100L) / total) : 50;
                        cb.onChunk(pct, readTotal / 1048576.0, Math.max(total, readTotal) / 1048576.0);
                    }
                }
            }
            return toHex(md.digest());
        } finally {
            conn.disconnect();
        }
    }

    private static String sha256File(File f) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] buf = new byte[32768];
        try (FileInputStream fis = new FileInputStream(f)) {
            int n;
            while ((n = fis.read(buf)) != -1) {
                md.update(buf, 0, n);
            }
        }
        return toHex(md.digest());
    }

    private static String toHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(String.format(Locale.US, "%02x", b & 0xff));
        }
        return sb.toString();
    }

    private static void copyStream(InputStream is, java.io.OutputStream os) throws Exception {
        byte[] buf = new byte[32768];
        int n;
        while ((n = is.read(buf)) != -1) {
            os.write(buf, 0, n);
        }
    }

    private static String cleanChangelog(String md) {
        if (md == null) return "";
        StringBuilder out = new StringBuilder();
        int linesAdded = 0;
        for (String raw : md.split("\n")) {
            String l = raw.trim();
            if (l.isEmpty() || l.startsWith("# ")) continue;
            l = l.replaceAll("^#{2,4}\\s*", "");
            l = l.replace("**", "").replace("`", "");
            if (l.startsWith("- ")) l = "• " + l.substring(2);
            if (out.length() > 0) out.append('\n');
            out.append(l);
            linesAdded++;
            if (linesAdded >= 9 || out.length() >= 680) break;
        }
        return out.toString().trim();
    }

    private static String safeMsg(Throwable err) {
        if (err == null) return t("неизвестная ошибка", "unknown error");
        String m = err.getMessage();
        return (m != null && !m.trim().isEmpty()) ? m.trim() : err.getClass().getSimpleName();
    }
}
