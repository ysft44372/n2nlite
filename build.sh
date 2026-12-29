#!/usr/bin/env bash
# Builds the N2n Lite APK without Gradle (aapt2 + javac + d8 + NDK cmake + apksigner).
set -euo pipefail

ROOT="$(cd "$(dirname "$0")" && pwd)"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/android-sdk}"
export JAVA_HOME="${JAVA_HOME:-$HOME/tools/jdk-17}"
export PATH="$JAVA_HOME/bin:$PATH"

SDK="$ANDROID_HOME"
BT="$SDK/build-tools/34.0.0"
PLATFORM="$SDK/platforms/android-34/android.jar"
CMAKE="$SDK/cmake/3.22.1/bin/cmake"
NDK="$SDK/ndk/26.1.10909125"
ABIS="${ABIS:-arm64-v8a armeabi-v7a x86_64 x86}"
MIN_API=28
VER_CODE="${VER_CODE:-2}"
VER_NAME="${VER_NAME:-1.1}"
OUT="$ROOT/build"

rm -rf "$OUT/classes" "$OUT/dex" "$OUT/stage" "$OUT/base.apk" \
       "$OUT/unsigned.apk" "$OUT/aligned.apk" "$OUT/n2nlite.apk"
mkdir -p "$OUT/classes" "$OUT/dex" "$OUT/stage/lib"

for abi in $ABIS; do
  bdir="$OUT/native/$abi"
  rm -rf "$bdir"
  mkdir -p "$bdir"
  echo "== native $abi"
  "$CMAKE" -S "$ROOT/app" -B "$bdir" \
    -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI="$abi" -DANDROID_PLATFORM="android-$MIN_API" \
    -DCMAKE_BUILD_TYPE=Release >/dev/null
  "$CMAKE" --build "$bdir" -j 2 >/dev/null
  mkdir -p "$OUT/stage/lib/$abi"
  cp "$bdir"/*.so "$OUT/stage/lib/$abi/"
  cp "$ROOT/app/src/main/jniLibs/$abi/libcrypto.so" "$OUT/stage/lib/$abi/"
done

echo "== resources/manifest"
"$BT/aapt2" link -o "$OUT/base.apk" -I "$PLATFORM" \
  --manifest "$ROOT/app/src/main/AndroidManifest.xml" \
  --min-sdk-version "$MIN_API" --target-sdk-version 33 \
  --version-code "$VER_CODE" --version-name "$VER_NAME"

echo "== javac"
"$JAVA_HOME/bin/javac" -source 8 -target 8 -Xlint:-options -classpath "$PLATFORM" \
  -d "$OUT/classes" $(find "$ROOT/app/src/main/java" -name "*.java")

echo "== d8"
"$BT/d8" --release --lib "$PLATFORM" --min-api "$MIN_API" --output "$OUT/dex" \
  $(find "$OUT/classes" -name "*.class")
cp "$OUT/dex/classes.dex" "$OUT/stage/classes.dex"

cp "$OUT/base.apk" "$OUT/unsigned.apk"
python3 - "$OUT/unsigned.apk" "$OUT/stage" <<'PY'
import sys, zipfile, os
apk, stage = sys.argv[1], sys.argv[2]
with zipfile.ZipFile(apk, "a", zipfile.ZIP_DEFLATED) as z:
    for root, dirs, files in os.walk(stage):
        for f in sorted(files):
            full = os.path.join(root, f)
            z.write(full, os.path.relpath(full, stage))
PY

echo "== zipalign + sign"
"$BT/zipalign" -f -p 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"
if [ ! -f "$ROOT/n2nlite.jks" ]; then
  keytool -genkeypair -keystore "$ROOT/n2nlite.jks" -alias n2nlite \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass n2nlite -keypass n2nlite \
    -dname "CN=N2n Lite, O=N2nLite, C=TR"
fi
"$BT/apksigner" sign --ks "$ROOT/n2nlite.jks" --ks-pass pass:n2nlite \
  --key-pass pass:n2nlite --out "$OUT/n2nlite.apk" "$OUT/aligned.apk"
"$BT/apksigner" verify --verbose "$OUT/n2nlite.apk" | head -8
ls -lh "$OUT/n2nlite.apk"
