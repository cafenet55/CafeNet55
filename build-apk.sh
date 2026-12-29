#!/usr/bin/env bash
# Build a signed, installable APK without Gradle/Android Studio.
# Needs: JDK 17 (javac, keytool) and Android SDK with
#   platforms;android-34  and  build-tools;34.0.0
# Usage:  ANDROID_SDK_ROOT=/path/to/sdk ./build-apk.sh
set -euo pipefail
cd "$(dirname "$0")"

SDK="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-$HOME/Android/Sdk}}"
BT="$SDK/build-tools/34.0.0"
ANDROID_JAR="$SDK/platforms/android-34/android.jar"
OUT="build/manual"
rm -rf "$OUT"
mkdir -p "$OUT/gen" "$OUT/classes" "$OUT/dex"

echo "==> Compiling resources"
"$BT/aapt2" compile --dir app/src/main/res -o "$OUT/res.zip"
# aapt2 wants a package attribute; Gradle takes it from `namespace`,
# so inject it into a temp copy and keep the source manifest clean.
sed 's|<manifest |<manifest package="ir.cafenet55.app" |' \
  app/src/main/AndroidManifest.xml > "$OUT/AndroidManifest.xml"
"$BT/aapt2" link \
  -o "$OUT/unsigned.apk" \
  -I "$ANDROID_JAR" \
  --manifest "$OUT/AndroidManifest.xml" \
  --java "$OUT/gen" \
  --min-sdk-version 24 --target-sdk-version 34 \
  --version-code 10 --version-name 1.0 \
  "$OUT/res.zip"

echo "==> Compiling Java"
find app/src/main/java "$OUT/gen" -name '*.java' > "$OUT/sources.txt"
javac -encoding UTF-8 -source 17 -target 17 \
  -classpath "$ANDROID_JAR" \
  -d "$OUT/classes" @"$OUT/sources.txt"

echo "==> Dexing"
# shellcheck disable=SC2046
"$BT/d8" --lib "$ANDROID_JAR" --min-api 24 --output "$OUT/dex" \
  $(find "$OUT/classes" -name '*.class')

echo "==> Packaging"
cp "$OUT/unsigned.apk" "$OUT/with-dex.apk"
(cd "$OUT/dex" && zip -q ../with-dex.apk classes.dex)
"$BT/zipalign" -f 4 "$OUT/with-dex.apk" "$OUT/aligned.apk"

echo "==> Signing (stable keystore; keep cafenet55.keystore private!)"
# The SAME key must sign every version, or Android refuses to update
# the installed app. It lives next to the project, never in git/zips.
KEYSTORE="${KEYSTORE:-$PWD/cafenet55.keystore}"
if [ ! -f "$KEYSTORE" ]; then
  keytool -genkeypair -keystore "$KEYSTORE" \
    -storepass android -keypass android -alias cafenet55 \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=CafeNet55, O=CafeNet, C=IR" >/dev/null 2>&1
fi
"$BT/apksigner" sign \
  --ks "$KEYSTORE" --ks-pass pass:android \
  --key-pass pass:android --ks-key-alias cafenet55 \
  --v1-signing-enabled true --v2-signing-enabled true \
  --v3-signing-enabled true \
  --out CafeNet55.apk "$OUT/aligned.apk"
"$BT/apksigner" verify --verbose CafeNet55.apk
"$BT/aapt2" dump badging CafeNet55.apk | sed -n '1,5p'
echo "==> Done: $(pwd)/CafeNet55.apk"
