#!/usr/bin/env bash
set -euo pipefail

APP_DIR="$(cd "$(dirname "$0")" && pwd)"
SDK="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
BT="$SDK/build-tools/35.0.0"
PLATFORM="$SDK/platforms/android-35/android.jar"
BUILD="$APP_DIR/build"
OUT_APK="${1:-$APP_DIR/../releases/NabuSuperControl-v3.0.apk}"
KEYSTORE="$APP_DIR/nabusuper-release.jks"

rm -rf "$BUILD"
mkdir -p "$BUILD/gen" "$BUILD/obj" "$BUILD/dex" "$(dirname "$OUT_APK")"

if [ ! -f "$KEYSTORE" ]; then
  keytool -genkeypair -v \
    -keystore "$KEYSTORE" \
    -alias nabusuper \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass nabusuper20 -keypass nabusuper20 \
    -dname "CN=NabuSuper, OU=KernelControl, O=NabuSuper, C=RU" >/dev/null 2>&1
fi

"$BT/aapt2" compile --dir "$APP_DIR/res" -o "$BUILD/res.zip"
"$BT/aapt2" link \
  -I "$PLATFORM" \
  --manifest "$APP_DIR/AndroidManifest.xml" \
  --java "$BUILD/gen" \
  --min-sdk-version 29 \
  --target-sdk-version 35 \
  -o "$BUILD/unaligned.apk" \
  "$BUILD/res.zip"

find "$APP_DIR/src" "$BUILD/gen" -name "*.java" > "$BUILD/sources.txt"
javac -source 11 -target 11 -encoding UTF-8 \
  -classpath "$PLATFORM" \
  -d "$BUILD/obj" \
  @"$BUILD/sources.txt"

"$BT/d8" --min-api 29 --lib "$PLATFORM" \
  --output "$BUILD/dex" \
  $(find "$BUILD/obj" -name "*.class")

(cd "$BUILD/dex" && zip -q -u "$BUILD/unaligned.apk" classes.dex)
"$BT/zipalign" -f -p 4 "$BUILD/unaligned.apk" "$BUILD/aligned.apk"
"$BT/apksigner" sign \
  --ks "$KEYSTORE" \
  --ks-key-alias nabusuper \
  --ks-pass pass:nabusuper20 \
  --key-pass pass:nabusuper20 \
  --out "$OUT_APK" \
  "$BUILD/aligned.apk"

"$BT/apksigner" verify --print-certs "$OUT_APK"
ls -lh "$OUT_APK"
