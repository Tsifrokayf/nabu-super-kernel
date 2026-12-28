### AnyKernel3 Ramdisk Mod Script
## NabuSuper v3.0 (4.14.180-NabuSuper-v3.0-HOS3) for Xiaomi Pad 5 (nabu) HyperOS 3 / Android 16

properties() { '
kernel.string=NabuSuper v3.0 HOS3 4.14.180 (4-State Adaptive Power: Deep Sleep + Eco Normal + 4K Video Core Sleep + Strict Game Mode 4-7 + 692MHz + BakaSU 35262 UAPI5)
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
NO_MAGISK_CHECK=1;

. tools/ak3-core.sh;

split_boot;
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
install_bundled_apk "$AKHOME/apk/KernelSU_v3.3.1_32680-release.apk" "KernelSU_v3.3.1_32680-release.apk" "KernelSU Official v3.3.1 (UAPI 5)";
