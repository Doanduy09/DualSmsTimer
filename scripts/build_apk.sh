#!/usr/bin/env bash
# [VERIFIED-GOLDEN: linux-ci-apk-builder | 2026-12-18 | DO NOT MODIFY UNLESS TARGETED]
set -euo pipefail

PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SDK_ROOT="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
if [[ -z "$SDK_ROOT" || ! -d "$SDK_ROOT" ]]; then
    echo "ERROR: ANDROID_HOME / ANDROID_SDK_ROOT is not set" >&2
    exit 1
fi

# Pick newest installed build-tools (>= 34) and platform (>= android-34)
BUILD_TOOLS="$(find "$SDK_ROOT/build-tools" -mindepth 1 -maxdepth 1 -type d | sort -V | tail -n 1)"
PLATFORM_DIR="$(find "$SDK_ROOT/platforms" -mindepth 1 -maxdepth 1 -type d -name 'android-3[4-9]*' | sort -V | tail -n 1)"

if [[ -z "$BUILD_TOOLS" || -z "$PLATFORM_DIR" ]]; then
    echo "Installing android-35 platform and build-tools;35.0.0 via sdkmanager..."
    yes | "$SDK_ROOT/cmdline-tools/latest/bin/sdkmanager" "platforms;android-35" "build-tools;35.0.0" >/dev/null
    BUILD_TOOLS="$SDK_ROOT/build-tools/35.0.0"
    PLATFORM_DIR="$SDK_ROOT/platforms/android-35"
fi

ANDROID_JAR="$PLATFORM_DIR/android.jar"
echo "Using BUILD_TOOLS=$BUILD_TOOLS"
echo "Using ANDROID_JAR=$ANDROID_JAR"

BUILD_DIR="$PROJECT_DIR/build"
CLASSES_DIR="$BUILD_DIR/classes"
DEX_DIR="$BUILD_DIR/dex"
TEST_CLASSES_DIR="$BUILD_DIR/test-classes"
DIST_DIR="$PROJECT_DIR/dist"
KEYSTORE_DIR="$PROJECT_DIR/keystore"

rm -rf "$BUILD_DIR"
mkdir -p "$CLASSES_DIR" "$DEX_DIR" "$TEST_CLASSES_DIR" "$DIST_DIR" "$KEYSTORE_DIR"

echo "[1/6] Compiling Android Java sources..."
mapfile -t JAVA_FILES < <(find "$PROJECT_DIR/src" -name '*.java' | sort)
javac -encoding UTF-8 --release 11 -cp "$ANDROID_JAR" -d "$CLASSES_DIR" "${JAVA_FILES[@]}"

echo "[2/6] Compiling & running Automated Lab Test Suite..."
javac -encoding UTF-8 --release 11 -cp "$ANDROID_JAR:$CLASSES_DIR" -d "$TEST_CLASSES_DIR" \
    "$PROJECT_DIR/test/com/doanduy/dualsms/SchedulerLogicTest.java"
java -cp "$CLASSES_DIR:$TEST_CLASSES_DIR:$ANDROID_JAR" com.doanduy.dualsms.SchedulerLogicTest

echo "[3/6] Packaging AndroidManifest.xml with aapt2..."
UNALIGNED_APK="$BUILD_DIR/unsigned-unaligned.apk"
"$BUILD_TOOLS/aapt2" link -o "$UNALIGNED_APK" -I "$ANDROID_JAR" --manifest "$PROJECT_DIR/AndroidManifest.xml"

echo "[4/6] Converting bytecode to classes.dex with D8..."
mapfile -t CLASS_FILES < <(find "$CLASSES_DIR" -name '*.class' | sort)
"$BUILD_TOOLS/d8" --min-api 33 --lib "$ANDROID_JAR" --output "$DEX_DIR" "${CLASS_FILES[@]}"
jar -uf "$UNALIGNED_APK" -C "$DEX_DIR" classes.dex

echo "[5/6] Aligning APK with zipalign (4-byte boundary)..."
ALIGNED_APK="$BUILD_DIR/unsigned-aligned.apk"
"$BUILD_TOOLS/zipalign" -f -p 4 "$UNALIGNED_APK" "$ALIGNED_APK"

echo "[6/6] Signing & verifying APK (v3 scheme)..."
KEYSTORE="$KEYSTORE_DIR/ci-signing.jks"
KS_PASS="${ANDROID_KS_PASS:-dualsms123}"
if [[ ! -f "$KEYSTORE" ]]; then
    keytool -genkeypair -v \
        -keystore "$KEYSTORE" \
        -alias dualsms \
        -keyalg RSA -keysize 2048 -validity 10000 \
        -storepass "$KS_PASS" -keypass "$KS_PASS" \
        -dname "CN=DualSmsTimer, OU=Mobile, O=DoanDuy, L=VN, ST=VN, C=VN" >/dev/null 2>&1
fi

FINAL_APK="$DIST_DIR/DualSmsTimer-v2.0.0.apk"
"$BUILD_TOOLS/apksigner" sign \
    --ks "$KEYSTORE" \
    --ks-key-alias dualsms \
    --ks-pass "pass:$KS_PASS" \
    --key-pass "pass:$KS_PASS" \
    --out "$FINAL_APK" \
    "$ALIGNED_APK"

"$BUILD_TOOLS/apksigner" verify --verbose "$FINAL_APK"
ls -lh "$FINAL_APK"
echo "BUILD SUCCESS: $FINAL_APK"
# [/VERIFIED-GOLDEN]
