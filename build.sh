#!/usr/bin/env bash
set -euo pipefail

# Reproducible CLI build script for Gingerbread Car Tracker (Android 2.3, API 9-10).
# Zero Gradle / AGP / external dependencies. Produces a zipaligned, v1 JAR-signed APK
# (SHA1withRSA + SHA-1 digest) compatible with Android 2.3 Dalvik (DEX v035).
#
# Optional environment variables:
#   ANDROID_HOME / ANDROID_SDK_ROOT : path to Android SDK
#   ANDROID_PLATFORM_API            : preferred platform API (default: 10, fallback: 9)
#   BUILD_TOOLS_DIR                 : explicit build-tools directory override
#   KEYSTORE_PATH                   : release keystore path (defaults to local gitignored debug keystore)
#   KEYSTORE_PASS                   : keystore password
#   KEY_ALIAS                       : signing key alias
#   KEY_PASS                        : key password
#   OUTPUT_APK                      : output APK path (default: build/gingerbread-car-tracker.apk)

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
BUILD_DIR="$ROOT_DIR/build"
GEN_DIR="$BUILD_DIR/gen"
OBJ_DIR="$BUILD_DIR/obj"
DEX_DIR="$BUILD_DIR/dex"
OUTPUT_APK="${OUTPUT_APK:-$BUILD_DIR/gingerbread-car-tracker.apk}"

echo "=== Gingerbread Car Tracker Build (API 9-10) ==="

# 1. Locate Android SDK
SDK_DIR="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
if [ -z "$SDK_DIR" ]; then
    for candidate in /opt/android-sdk "$HOME/Android/Sdk" "$HOME/Library/Android/sdk" /usr/lib/android-sdk; do
        if [ -d "$candidate" ]; then
            SDK_DIR="$candidate"
            break
        fi
    done
fi

if [ -z "$SDK_DIR" ] || [ ! -d "$SDK_DIR" ]; then
    echo "ERROR: Android SDK not found. Set ANDROID_HOME or ANDROID_SDK_ROOT." >&2
    exit 1
fi
echo "Android SDK: $SDK_DIR"

# 2. Locate Android 2.3 platform android.jar (API 10 preferred, API 9 supported)
PREFERRED_API="${ANDROID_PLATFORM_API:-10}"
ANDROID_JAR=""
for api in "$PREFERRED_API" 10 9; do
    if [ -f "$SDK_DIR/platforms/android-$api/android.jar" ]; then
        ANDROID_JAR="$SDK_DIR/platforms/android-$api/android.jar"
        break
    fi
done

if [ -z "$ANDROID_JAR" ]; then
    echo "ERROR: Android 2.3 platform android.jar (API 9 or 10) not found under $SDK_DIR/platforms." >&2
    echo "Install it cleanly with:" >&2
    echo "  sdkmanager \"platforms;android-10\"" >&2
    exit 1
fi
echo "Platform JAR: $ANDROID_JAR"

# 3. Locate Android SDK build-tools
if [ -n "${BUILD_TOOLS_DIR:-}" ]; then
    BT_DIR="$BUILD_TOOLS_DIR"
else
    BT_DIR=""
    # Prefer the newest build-tools version that includes classic aapt (best for Gingerbread)
    if [ -d "$SDK_DIR/build-tools" ]; then
        while IFS= read -r dir; do
            if [ -x "$dir/aapt" ]; then
                BT_DIR="$dir"
                break
            fi
        done < <(find "$SDK_DIR/build-tools" -mindepth 1 -maxdepth 1 -type d | sort -Vr)

        # Fallback: any build-tools directory containing aapt2
        if [ -z "$BT_DIR" ]; then
            while IFS= read -r dir; do
                if [ -x "$dir/aapt2" ]; then
                    BT_DIR="$dir"
                    break
                fi
            done < <(find "$SDK_DIR/build-tools" -mindepth 1 -maxdepth 1 -type d | sort -Vr)
        fi
    fi
fi

if [ -z "$BT_DIR" ] || [ ! -d "$BT_DIR" ]; then
    echo "ERROR: No Android build-tools found under $SDK_DIR/build-tools." >&2
    echo "Install with: sdkmanager \"build-tools;34.0.0\"" >&2
    exit 1
fi
echo "Build-Tools: $BT_DIR"

AAPT=""
AAPT2=""
[ -x "$BT_DIR/aapt" ] && AAPT="$BT_DIR/aapt"
[ -x "$BT_DIR/aapt2" ] && AAPT2="$BT_DIR/aapt2"

D8=""
DX=""
if [ -x "$BT_DIR/d8" ]; then
    D8="$BT_DIR/d8"
elif command -v d8 >/dev/null 2>&1; then
    D8="$(command -v d8)"
elif [ -x "$BT_DIR/dx" ]; then
    DX="$BT_DIR/dx"
fi

if [ -z "$D8" ] && [ -z "$DX" ]; then
    echo "ERROR: Neither d8 nor dx found in $BT_DIR or PATH." >&2
    exit 1
fi

ZIPALIGN="$BT_DIR/zipalign"
if [ ! -x "$ZIPALIGN" ]; then
    echo "ERROR: zipalign not found in $BT_DIR." >&2
    exit 1
fi

APKSIGNER=""
[ -x "$BT_DIR/apksigner" ] && APKSIGNER="$BT_DIR/apksigner"

# 4. Detect javac and pick bytecode target (Java 7 when supported by JDK, Java 8 on JDK 20+)
JAVAC_VER_STR="$(javac -version 2>&1)"
echo "Compiler: $JAVAC_VER_STR"
JAVAC_MAJOR="$(echo "$JAVAC_VER_STR" | sed -nE 's/.* ([0-9]+)(\.[0-9]+)?.*/\1/p' | head -n 1)"
if [ "$JAVAC_MAJOR" = "1" ]; then
    # Legacy JDK 1.7 / 1.8 version format
    JAVAC_SOURCE="1.7"
    JAVAC_TARGET="1.7"
elif [ -n "$JAVAC_MAJOR" ] && [ "$JAVAC_MAJOR" -le 19 ]; then
    JAVAC_SOURCE="1.7"
    JAVAC_TARGET="1.7"
else
    # JDK 20+ removed -source/-target 1.7; compiling with 1.8 against android-10.jar
    # and dexing with d8 --min-api 9 still emits pure Dalvik DEX v035 bytecode.
    JAVAC_SOURCE="1.8"
    JAVAC_TARGET="1.8"
fi
echo "Java bytecode target: -source $JAVAC_SOURCE -target $JAVAC_TARGET (bootclasspath: android.jar)"

# 5. Clean output directories
rm -rf "$GEN_DIR" "$OBJ_DIR" "$DEX_DIR"
mkdir -p "$GEN_DIR" "$OBJ_DIR" "$DEX_DIR"

UNALIGNED_APK="$BUILD_DIR/app-unaligned.apk"
ALIGNED_APK="$BUILD_DIR/app-aligned.apk"
rm -f "$UNALIGNED_APK" "$ALIGNED_APK" "$OUTPUT_APK"

# 6. Compile resources & generate R.java
if [ -n "$AAPT" ]; then
    echo "[1/5] Compiling resources with aapt..."
    "$AAPT" package -f -m \
        -J "$GEN_DIR" \
        -M "$ROOT_DIR/AndroidManifest.xml" \
        -S "$ROOT_DIR/res" \
        -I "$ANDROID_JAR" \
        -F "$UNALIGNED_APK"
else
    echo "[1/5] Compiling resources with aapt2..."
    FLAT_ZIP="$BUILD_DIR/res.flata"
    rm -f "$FLAT_ZIP"
    "$AAPT2" compile --dir "$ROOT_DIR/res" -o "$FLAT_ZIP"
    "$AAPT2" link \
        --min-sdk-version 9 \
        --target-sdk-version 10 \
        -I "$ANDROID_JAR" \
        --manifest "$ROOT_DIR/AndroidManifest.xml" \
        --java "$GEN_DIR" \
        -o "$UNALIGNED_APK" \
        "$FLAT_ZIP"
fi

# 7. Compile Java sources strictly against Android 2.3 android.jar bootclasspath
echo "[2/5] Compiling Java sources..."
JAVA_FILES=()
while IFS= read -r f; do
    JAVA_FILES+=("$f")
done < <(find "$ROOT_DIR/src" "$GEN_DIR" -name '*.java' | sort)

javac -Xlint:-options \
    -encoding UTF-8 \
    -source "$JAVAC_SOURCE" \
    -target "$JAVAC_TARGET" \
    -bootclasspath "$ANDROID_JAR" \
    -classpath "$ANDROID_JAR" \
    -d "$OBJ_DIR" \
    "${JAVA_FILES[@]}"

# 8. Convert .class files to Dalvik DEX v035 (API 9 compatible)
echo "[3/5] Converting bytecode to Dalvik classes.dex (min-api 9)..."
CLASS_FILES=()
while IFS= read -r f; do
    CLASS_FILES+=("$f")
done < <(find "$OBJ_DIR" -name '*.class' | sort)

if [ -n "$D8" ]; then
    "$D8" --release --min-api 9 --lib "$ANDROID_JAR" --output "$DEX_DIR" "${CLASS_FILES[@]}"
else
    "$DX" --dex --output="$DEX_DIR/classes.dex" "$OBJ_DIR"
fi

if [ ! -f "$DEX_DIR/classes.dex" ]; then
    echo "ERROR: classes.dex was not generated." >&2
    exit 1
fi

# Verify DEX header magic is 035 (mandatory for Android 2.3 Dalvik)
DEX_MAGIC="$(head -c 7 "$DEX_DIR/classes.dex" | tr '\n' ' ')"
echo "DEX header: $DEX_MAGIC"
if [ "$DEX_MAGIC" != "dex 035" ]; then
    echo "ERROR: Expected Dalvik DEX version 035 for Android 2.3, got '$DEX_MAGIC'." >&2
    exit 1
fi

# 9. Package classes.dex into APK
echo "[4/5] Packaging classes.dex into APK..."
if [ -n "$AAPT" ]; then
    (cd "$DEX_DIR" && "$AAPT" add "$UNALIGNED_APK" classes.dex >/dev/null)
else
    (cd "$DEX_DIR" && zip -q -u "$UNALIGNED_APK" classes.dex)
fi

# 10. Prepare local debug keystore (gitignored) if no release keystore provided
KEYSTORE_PATH="${KEYSTORE_PATH:-$ROOT_DIR/keystore/debug.keystore}"
KEYSTORE_PASS="${KEYSTORE_PASS:-android}"
KEY_ALIAS="${KEY_ALIAS:-androiddebugkey}"
KEY_PASS="${KEY_PASS:-android}"

if [ ! -f "$KEYSTORE_PATH" ]; then
    echo "Generating local gitignored Gingerbread-compatible RSA debug keystore at $KEYSTORE_PATH..."
    mkdir -p "$(dirname "$KEYSTORE_PATH")"
    keytool -genkeypair -v \
        -keystore "$KEYSTORE_PATH" \
        -storetype JKS \
        -storepass "$KEYSTORE_PASS" \
        -alias "$KEY_ALIAS" \
        -keypass "$KEY_PASS" \
        -keyalg RSA \
        -keysize 2048 \
        -sigalg SHA1withRSA \
        -validity 10000 \
        -dname "CN=Android Debug,O=Android,C=US" >/dev/null 2>&1
fi

# 11. Align and sign with APK Signature Scheme v1 (JAR signing, SHA1withRSA + SHA-1)
# Mandatory for Android 2.3 Gingerbread (v2/v3-only or SHA-256 JAR signatures fail with Parse Error).
echo "[5/5] Zipaligning and signing APK (Scheme v1 JAR / SHA1withRSA)..."
if [ -n "$APKSIGNER" ]; then
    "$ZIPALIGN" -f 4 "$UNALIGNED_APK" "$ALIGNED_APK"
    "$APKSIGNER" sign \
        --ks "$KEYSTORE_PATH" \
        --ks-key-alias "$KEY_ALIAS" \
        --ks-pass "pass:$KEYSTORE_PASS" \
        --key-pass "pass:$KEY_PASS" \
        --min-sdk-version 9 \
        --v1-signer-name CERT \
        --v1-signing-enabled true \
        --v2-signing-enabled false \
        --v3-signing-enabled false \
        --v4-signing-enabled false \
        --out "$OUTPUT_APK" \
        "$ALIGNED_APK"
    "$APKSIGNER" verify --verbose --min-sdk-version 9 "$OUTPUT_APK"
else
    # jarsigner must run BEFORE zipalign
    jarsigner -sigalg SHA1withRSA -digestalg SHA1 \
        -keystore "$KEYSTORE_PATH" \
        -storepass "$KEYSTORE_PASS" \
        -keypass "$KEY_PASS" \
        "$UNALIGNED_APK" "$KEY_ALIAS"
    "$ZIPALIGN" -f 4 "$UNALIGNED_APK" "$OUTPUT_APK"
    jarsigner -verify "$OUTPUT_APK"
fi

"$ZIPALIGN" -c 4 "$OUTPUT_APK"

APK_SIZE="$(wc -c < "$OUTPUT_APK" | tr -d ' ')"
echo ""
echo "BUILD SUCCESSFUL!"
echo "Signed APK: $OUTPUT_APK ($APK_SIZE bytes)"
echo "Install via USB: adb install -r \"$OUTPUT_APK\""
