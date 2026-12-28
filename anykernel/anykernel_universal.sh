### AnyKernel3 Ramdisk Mod Script
## NabuSuper Universal v3.0 Super-Kernel for Xiaomi Pad 5 (nabu)
## Auto-detects HyperOS 3 / MIUI (4.14.180-NabuSuper-v3.0-HOS3) vs Modern AOSP 14-17 (4.14.357-NabuSuper-v3.0-AOSP)

properties() { '
kernel.string=NabuSuper Universal v3.0 (4-State Adaptive Power + 692MHz + BakaSU 35262 UAPI5 / KSU-Next + Bundled KernelSU & Control v3.0)
do.devicecheck=1
do.modules=0
do.systemless=1
do.cleanup=1
do.cleanuponabort=0
device.name1=nabu
device.name2=NABU
device.name3=21051182G
device.name4=21051182C
device.name5=
supported.versions=
supported.patchlevels=
supported.vendorpatchlevels=
'; }

BLOCK=boot;
IS_SLOT_DEVICE=1;
RAMDISK_COMPRESSION=auto;
PATCH_VBMETA_FLAG=auto;

. tools/ak3-core.sh;

split_boot;

TARGET="";
REASON="";

if [ -f /data/local/tmp/nabusuper_force ]; then
  FORCE_VAL="$(tr -d '[:space:]' < /data/local/tmp/nabusuper_force 2>/dev/null)";
  case "$FORCE_VAL" in
    hos3|hyperos|miui) TARGET="hos3"; REASON="manual override (/data/local/tmp/nabusuper_force)";;
    aosp|crdroid|los)  TARGET="aosp"; REASON="manual override (/data/local/tmp/nabusuper_force)";;
  esac;
fi;

if [ -z "$TARGET" ]; then
  MI_OS="$(getprop ro.mi.os.version.name 2>/dev/null)";
  MIUI_VER="$(getprop ro.miui.ui.version.name 2>/dev/null)";
  if [ -n "$MI_OS" ] || [ -n "$MIUI_VER" ]; then
    TARGET="hos3";
    REASON="ROM props (mi.os=${MI_OS:-none}, miui=${MIUI_VER:-none})";
  elif [ -d /mi_ext ] || [ -d /mnt/vendor/mi_ext ]; then
    TARGET="hos3";
    REASON="mi_ext partition present";
  elif [ -f "$SPLITIMG/kernel" ] && strings "$SPLITIMG/kernel" 2>/dev/null | grep -qiE "moon-os3|bpf-os3|NabuSuper-.*HOS3|qpnp-smb5-nabu|mi_reclaim"; then
    TARGET="hos3";
    REASON="HyperOS/MIUI kernel signature in current boot";
  elif [ -f "$SPLITIMG/ramdisk.cpio" ] && [ "$(wc -c < "$SPLITIMG/ramdisk.cpio" 2>/dev/null || echo 0)" -gt 12582912 ]; then
    TARGET="hos3";
    REASON="HyperOS ramdisk (>12 MiB) in current boot";
  else
    TARGET="aosp";
    REASON="Modern AOSP / LineageOS / crDroid environment";
  fi;
fi;

rm -f "$AKHOME/Image" "$AKHOME/Image.gz";
if [ "$TARGET" = "hos3" ]; then
  ui_print " ";
  ui_print "- Detected: HyperOS / MIUI ($REASON)";
  ui_print "- Selecting: 4.14.180-NabuSuper-v3.0-HOS3 (4-State Adaptive Power + BakaSU 35262 UAPI5)";
  cp -f "$AKHOME/kernels/Image-hos3" "$AKHOME/Image";
  NO_MAGISK_CHECK=1;
else
  ui_print " ";
  ui_print "- Detected: Modern AOSP ($REASON)";
  ui_print "- Selecting: 4.14.357-NabuSuper-v3.0-AOSP (4-State Adaptive Power + KSU-Next v3.3.0)";
  cp -f "$AKHOME/kernels/Image-aosp.gz" "$AKHOME/Image.gz";
fi;

flash_boot;


install_bundled_apk() {
  SRC_APK="$1"
  OUT_NAME="$2"
  LABEL="$3"
  [ -f "$SRC_APK" ] || return 0
  ui_print "- Bundled app: $LABEL"
  if [ -d /sdcard/Download ]; then
    cp -f "$SRC_APK" "/sdcard/Download/$OUT_NAME" 2>/dev/null || true
  fi
  INSTALLED_NOW=0
  if [ -x /system/bin/pm ] && [ "$(getprop sys.boot_completed 2>/dev/null)" = "1" ]; then
    cp -f "$SRC_APK" "/data/local/tmp/$OUT_NAME" 2>/dev/null || true
    chmod 644 "/data/local/tmp/$OUT_NAME" 2>/dev/null || true
    if /system/bin/pm install -r "/data/local/tmp/$OUT_NAME" >/dev/null 2>&1; then
      ui_print "  -> Installed directly via pm"
      INSTALLED_NOW=1
    fi
    rm -f "/data/local/tmp/$OUT_NAME" 2>/dev/null || true
  fi
  if [ "$INSTALLED_NOW" = "0" ] && [ -d /data/adb/service.d ]; then
    mkdir -p /data/adb/nabusuper_pending
    cp -f "$SRC_APK" "/data/adb/nabusuper_pending/$OUT_NAME" 2>/dev/null || true
    chmod 644 "/data/adb/nabusuper_pending/$OUT_NAME" 2>/dev/null || true
    cat << 'EOF_HOOK' > /data/adb/service.d/99_nabusuper_apk_install.sh
#!/system/bin/sh
i=0
while [ "$(getprop sys.boot_completed)" != "1" ] && [ "$i" -lt 60 ]; do
  sleep 2
  i=$((i + 1))
done
sleep 6
if [ -d /data/adb/nabusuper_pending ]; then
  for f in /data/adb/nabusuper_pending/*.apk; do
    [ -f "$f" ] || continue
    pm install -r "$f" >/dev/null 2>&1 || true
    rm -f "$f"
  done
  rmdir /data/adb/nabusuper_pending 2>/dev/null || true
fi
rm -f "$0"
EOF_HOOK
    chmod 755 /data/adb/service.d/99_nabusuper_apk_install.sh
    ui_print "  -> Queued one-shot auto-install on next boot"
  elif [ "$INSTALLED_NOW" = "0" ]; then
    ui_print "  -> Saved to /sdcard/Download/$OUT_NAME"
  fi
}

ui_print " ";
install_bundled_apk "$AKHOME/apk/NabuSuperControl-v3.0.apk" "NabuSuperControl-v3.0.apk" "NabuSuper Control v3.0";
if [ "$TARGET" = "hos3" ]; then
  install_bundled_apk "$AKHOME/apk/KernelSU_v3.3.1_32680-release.apk" "KernelSU_v3.3.1_32680-release.apk" "KernelSU Official v3.3.1 (UAPI 5)";
else
  install_bundled_apk "$AKHOME/apk/KernelSU_Next_v3.4.2_33355-release.apk" "KernelSU_Next_v3.4.2_33355-release.apk" "KernelSU-Next v3.4.2";
fi;
