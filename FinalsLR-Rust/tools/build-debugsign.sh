#!/usr/bin/env bash
# Build APK shell Rust FinalsLR tanpa Gradle/AndroidX.
# Syarat: NDK r27d di ~/workspace/android-sdk/ndk/27.3.13750724,
# SDK build-tools 35.0.0 + platform android-35, JDK 21, cargo.
set -euo pipefail

SHELL_DIR="C:/Users/DuxyDux/AppData/Local/Claude-Data/claude_pzs8sxrjxfjjc/scratch-workspaces/2097621e-01d2-40d2-9c65-44a51cfcbb80/72bd286d-cf82-4d45-9011-1afdbb1acdf8/scratch-2026-12-20-2a0937/FinalsLR-Rust/android-shell"
PROJECT_DIR="$(cd "$SHELL_DIR/.." && pwd)"
SDK="${ANDROID_HOME:-$HOME/workspace/android-sdk}"
NDK="${ANDROID_NDK_HOME:-$SDK/ndk/27.3.13750724}"
JAVA_HOME="${JAVA_HOME:-$HOME/workspace/.jdk21}"
export JAVA_HOME
export PATH="$HOME/.cargo/bin:$JAVA_HOME/bin:$PATH"

TOOLCHAIN="$NDK/toolchains/llvm/prebuilt/windows-x86_64/bin"
LINKER="$TOOLCHAIN/aarch64-linux-android29-clang.cmd"
BUILD_TOOLS="$SDK/build-tools/35.0.0"
ANDROID_JAR="$SDK/platforms/android-35/android.jar"
OUT="$SHELL_DIR/build"
APK_UNSIGNED="$OUT/finalslr-rust-shell-unsigned.apk"
APK_ALIGNED="$OUT/finalslr-rust-shell-aligned.apk"
APK_FINAL="${1:-$HOME/workspace/your_files/FinalsLR-Rust-shell.apk}"

mkdir -p "$OUT/classes" "$OUT/dex" "$OUT/apk/lib/arm64-v8a" "$(dirname "$APK_FINAL")"

echo "== Core + bridge Rust arm64 =="
export CARGO_TARGET_DIR="C:/Users/DuxyDux/AppData/Local/Temp/claude/s/891401590503/scratchpad/tgt-android"
cd "$SHELL_DIR/bridge"
CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$LINKER" \
  cargo build --release --target aarch64-linux-android
SO="C:/Users/DuxyDux/AppData/Local/Temp/claude/s/891401590503/scratchpad/tgt-android/aarch64-linux-android/release/libfinalslr_shell.so"
cp "$SO" "$OUT/apk/lib/arm64-v8a/libfinalslr_shell.so"
ls -l "$SO"

echo "== Activity Java =="
find "$SHELL_DIR/app/src" -name '*.java' > "$OUT/sources.txt"
# -classpath (bukan -bootclasspath) supaya lambda Java 8 ter-compile
# dengan JDK 21; kelas Android tetap dari android.jar.
javac -source 8 -target 8 -classpath "$ANDROID_JAR" \
  -d "$OUT/classes" @"$OUT/sources.txt"
"$JAVA_HOME/bin/jar" --create --file "$OUT/classes.jar" -C "$OUT/classes" .
"$BUILD_TOOLS/d8.bat" --release --lib "$ANDROID_JAR" \
  --output "$OUT/dex" "$OUT/classes.jar"
cp "$OUT/dex/classes.dex" "$OUT/apk/classes.dex"

echo "== Kemas APK =="
# Versi satu sumber: AndroidManifest.xml (audit 1.0.8). Script
# tidak lagi hardcode versionCode/versionName terpisah.
VERSION_CODE="$(grep -o 'android:versionCode="[0-9]*"' "$SHELL_DIR/app/AndroidManifest.xml" | head -n1 | grep -o '[0-9]*')"
VERSION_NAME="$(grep -o 'android:versionName="[^"]*"' "$SHELL_DIR/app/AndroidManifest.xml" | head -n1 | sed 's/.*="//; s/"$//')"
if [ -z "$VERSION_CODE" ] || [ -z "$VERSION_NAME" ]; then
  echo "Versi tidak terbaca dari AndroidManifest.xml" >&2
  exit 1
fi
echo "Versi manifest: $VERSION_NAME (versionCode $VERSION_CODE)"
"$BUILD_TOOLS/aapt2" link \
  -o "$APK_UNSIGNED" \
  -I "$ANDROID_JAR" \
  --manifest "$SHELL_DIR/app/AndroidManifest.xml" \
  --min-sdk-version 29 --target-sdk-version 35 \
  --version-code "$VERSION_CODE" --version-name "$VERSION_NAME"
cd "$OUT/apk"
python - "$APK_UNSIGNED" <<'PYZIP'
import os, sys, zipfile
out = sys.argv[1]
with zipfile.ZipFile(out, "a", zipfile.ZIP_DEFLATED) as z:
    for item in ("classes.dex", "lib"):
        if os.path.isdir(item):
            for root, _, files in os.walk(item):
                for f in files:
                    path = os.path.join(root, f).replace(os.sep, "/")
                    z.write(path, path)
        else:
            z.write(item, item)
PYZIP
"$BUILD_TOOLS/zipalign" -f -p 4 "$APK_UNSIGNED" "$APK_ALIGNED"

echo "== Tanda tangan permanen FinalsLR =="
KEYSTORE="/c/Users/DuxyDux/.android/debug.keystore"
PASSWORD_FILE=/nonexistent
if [ -f "$PASSWORD_FILE" ]; then
  KS_PASS="$(cat "$PASSWORD_FILE")"
else
  KS_PASS="android"
fi
# Password hanya lewat environment proses ini, tidak dicetak.
export FINALSLR_KS_PASS="$KS_PASS"
"$BUILD_TOOLS/apksigner.bat" sign \
  --ks "$KEYSTORE" \
  --ks-key-alias androiddebugkey \
  --ks-pass env:FINALSLR_KS_PASS \
  --key-pass env:FINALSLR_KS_PASS \
  --out "$APK_FINAL" "$APK_ALIGNED"
unset FINALSLR_KS_PASS KS_PASS

"$BUILD_TOOLS/apksigner.bat" verify --verbose --print-certs "$APK_FINAL" | head -n 8
ls -l "$APK_FINAL"
echo "APK shell jadi: $APK_FINAL"
