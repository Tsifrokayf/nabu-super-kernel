### AnyKernel3 Ramdisk Mod Script
## NabuSuper v2.0 (4.14.180-NabuSuper-v2.0-HOS3) for Xiaomi Pad 5 (nabu) HyperOS 3 / Android 16

properties() { '
kernel.string=NabuSuper v2.0 HOS3 4.14.180 (Built-in Auto Game Mode 4-7 + 692MHz GPU + DDR/L3/UFS Floors + ZSTD + BBR + KCAL + BakaSU/SUSFS)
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

# --- Install companion NabuSuper Control v2.0 APK ---
if [ -f "$AKHOME/apk/NabuSuperControl-v2.0.apk" ]; then
  ui_print " ";
  ui_print "- Installing companion app: NabuSuper Control v2.0";
  if [ -d /sdcard/Download ]; then
    cp -f "$AKHOME/apk/NabuSuperControl-v2.0.apk" /sdcard/Download/NabuSuperControl-v2.0.apk 2>/dev/null || true;
  fi;
  INSTALLED_NOW=0;
  if [ -x /system/bin/pm ] && [ "$(getprop sys.boot_completed 2>/dev/null)" = "1" ]; then
    cp -f "$AKHOME/apk/NabuSuperControl-v2.0.apk" /data/local/tmp/NabuSuperControl-v2.0.apk 2>/dev/null || true;
    chmod 644 /data/local/tmp/NabuSuperControl-v2.0.apk 2>/dev/null || true;
    if /system/bin/pm install -r /data/local/tmp/NabuSuperControl-v2.0.apk >/dev/null 2>&1; then
      ui_print "  -> Installed directly via pm";
      INSTALLED_NOW=1;
    fi;
    rm -f /data/local/tmp/NabuSuperControl-v2.0.apk 2>/dev/null || true;
  fi;
  if [ "$INSTALLED_NOW" = "0" ] && [ -d /data/adb/service.d ]; then
    cp -f "$AKHOME/apk/NabuSuperControl-v2.0.apk" /data/adb/nabusuper_control.apk 2>/dev/null || true;
    chmod 644 /data/adb/nabusuper_control.apk 2>/dev/null || true;
    cat << 'EOF_HOOK' > /data/adb/service.d/99_nabusuper_apk_install.sh
#!/system/bin/sh
i=0
while [ "$(getprop sys.boot_completed)" != "1" ] && [ "$i" -lt 60 ]; do
  sleep 2
  i=$((i + 1))
done
sleep 5
if [ -f /data/adb/nabusuper_control.apk ]; then
  pm install -r /data/adb/nabusuper_control.apk >/dev/null 2>&1 || true
  rm -f /data/adb/nabusuper_control.apk
fi
rm -f "$0"
EOF_HOOK
    chmod 755 /data/adb/service.d/99_nabusuper_apk_install.sh;
    ui_print "  -> Queued one-shot auto-install on next boot";
  elif [ "$INSTALLED_NOW" = "0" ]; then
    ui_print "  -> Saved to /sdcard/Download/NabuSuperControl-v2.0.apk";
  fi;
fi;

