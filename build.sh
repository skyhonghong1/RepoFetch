#!/bin/bash
# 手动构建 APK（不依赖 Gradle）
# 依赖：JDK 17、Android SDK（platforms/android-35、build-tools/35.0.0）
set -e

SDK=${ANDROID_SDK:-$HOME/Android/Sdk}
BT=${BUILD_TOOLS:-$SDK/build-tools/35.0.0}
PLATFORM=${PLATFORM_JAR:-$SDK/platforms/android-35/android.jar}
ROOT=$(cd "$(dirname "$0")" && pwd)
OUT=$ROOT/build-out
APK_NAME=${APK_NAME:-RepoFetch-1.8.0.apk}

rm -rf "$OUT"
mkdir -p "$OUT/res" "$OUT/gen" "$OUT/classes" "$OUT/dex"

echo "== aapt2 compile =="
"$BT/aapt2" compile --dir "$ROOT/app/src/main/res" -o "$OUT/res/resources.zip"

echo "== aapt2 link =="
"$BT/aapt2" link -o "$OUT/base.apk" \
  -I "$PLATFORM" \
  --manifest "$ROOT/app/src/main/AndroidManifest.xml" \
  --java "$OUT/gen" \
  --min-sdk-version 24 --target-sdk-version 34 \
  --version-code 13 --version-name 1.8.0 \
  "$OUT/res/resources.zip"

echo "== javac =="
find "$ROOT/app/src/main/java" "$OUT/gen" -name "*.java" > "$OUT/sources.txt"
javac -source 8 -target 8 -encoding UTF-8 -bootclasspath "$PLATFORM" \
  -d "$OUT/classes" @"$OUT/sources.txt"

echo "== d8 =="
find "$OUT/classes" -name "*.class" > "$OUT/classes.txt"
"$BT/d8" --lib "$PLATFORM" --min-api 24 --release --output "$OUT/dex" @"$OUT/classes.txt"

echo "== package =="
(cd "$OUT/dex" && zip -q -X "$OUT/base.apk" classes.dex)
"$BT/zipalign" -f -p 4 "$OUT/base.apk" "$OUT/aligned.apk"

echo "== sign =="
KS=${KEYSTORE:-$ROOT/dev.keystore}
if [ ! -f "$KS" ]; then
  keytool -genkeypair -keystore "$KS" -storepass android -keypass android \
    -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=RepoFetch, OU=Android, O=RepoFetch, L=NA, S=NA, C=CN" >/dev/null 2>&1
fi
"$BT/apksigner" sign --ks "$KS" --ks-pass pass:android --key-pass pass:android \
  --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true \
  --out "$ROOT/$APK_NAME" "$OUT/aligned.apk"

"$BT/apksigner" verify "$ROOT/$APK_NAME"
ls -lh "$ROOT/$APK_NAME"
