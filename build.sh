#!/bin/bash
# Build Free Photo Blur without Gradle.
#   ./build.sh            build a debug-signed APK  (build/blur-faces.apk)
#   ./build.sh <serial>   build the APK, install it on that device and launch it
#
# aapt2, javac, d8, zipalign and apksigner are called directly, which is why this
# needs no Gradle, no wrapper and no network. Two things to know if you change it:
#
#   * a manual `aapt2 link` has no Android Gradle Plugin to inject the package
#     name, so AndroidManifest.xml carries package= itself;
#   * --release 11 keeps the class files inside d8's comfort zone whatever JDK
#     happens to be installed.
#
# DEBUGGABLE=1 marks the build debuggable, so `adb run-as` can read the app's
# private files while testing. Leave it unset for anything you hand over.
set -euo pipefail

SDK="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
BT="$SDK/build-tools/36.0.0"
PLATFORM="$SDK/platforms/android-36/android.jar"
ADB="$SDK/platform-tools/adb"
MIN_SDK=26
TARGET_SDK=36
PKG=com.cmein.blurfaces
APK=build/blur-faces.apk

export JAVA_HOME="${JAVA_HOME:-$(/usr/libexec/java_home)}"
export PATH="$JAVA_HOME/bin:$PATH"

SERIAL="${1:-}"

cd "$(dirname "$0")"
for tool in "$BT/aapt2" "$BT/d8" "$BT/zipalign" "$BT/apksigner"; do
    [ -x "$tool" ] || { echo "missing build tool: $tool" >&2; exit 1; }
done
[ -f "$PLATFORM" ] || { echo "missing platform: $PLATFORM" >&2; exit 1; }

rm -rf build
mkdir -p build/gen build/cls build/dex

echo "[1/5] resources"
"$BT/aapt2" compile --dir res -o build/res.zip
"$BT/aapt2" link -o build/linked.apk -I "$PLATFORM" \
    --manifest AndroidManifest.xml --java build/gen build/res.zip \
    --min-sdk-version $MIN_SDK --target-sdk-version $TARGET_SDK --auto-add-overlay \
    ${DEBUGGABLE:+--debug-mode}

echo "[2/5] java"
javac -encoding UTF-8 --release 11 -Xlint:-options -cp "$PLATFORM" -d build/cls \
    $(find src build/gen -name '*.java')

echo "[3/5] dex"
"$BT/d8" --min-api $MIN_SDK --lib "$PLATFORM" --output build/dex \
    $(find build/cls -name '*.class')

echo "[4/5] package"
cp build/linked.apk build/unaligned.apk
(cd build/dex && zip -q ../unaligned.apk classes.dex)

echo "[5/5] align + sign"
"$BT/zipalign" -f 4 build/unaligned.apk build/aligned.apk
"$BT/apksigner" sign --min-sdk-version $MIN_SDK \
    --ks "$HOME/.android/debug.keystore" --ks-pass pass:android --key-pass pass:android \
    --ks-key-alias androiddebugkey \
    --out "$APK" build/aligned.apk
"$BT/apksigner" verify "$APK"

echo "done: $APK ($(du -h "$APK" | cut -f1))"

if [ -n "$SERIAL" ]; then
    echo "installing on $SERIAL"
    "$ADB" -s "$SERIAL" install -r "$APK"
    "$ADB" -s "$SERIAL" shell am start -n $PKG/.MainActivity
fi
