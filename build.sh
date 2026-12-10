#!/usr/bin/env bash
# 无 Gradle 轻量构建脚本：aapt2 + javac + d8 + zipalign + apksigner 直出 APK
set -euo pipefail

cd "$(dirname "$0")"

# 1. 查找 Android SDK
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
if [ -z "$SDK" ]; then
  for cand in "$HOME/Library/Android/sdk" "$HOME/Android/Sdk" "/usr/local/share/android-sdk"; do
    if [ -d "$cand" ]; then SDK="$cand"; break; fi
  done
fi
if [ -z "$SDK" ] || [ ! -d "$SDK" ]; then
  echo "ERROR: 未找到 Android SDK，请设置 ANDROID_HOME 环境变量。" >&2
  exit 1
fi

# 2. 查找 build-tools（优先 34.x，可通过 ANDROID_BUILD_TOOLS 指定）
BT="${ANDROID_BUILD_TOOLS:-}"
if [ -z "$BT" ]; then
  if [ -d "$SDK/build-tools/34.0.0" ]; then
    BT="$SDK/build-tools/34.0.0"
  else
    BT="$(ls -d "$SDK/build-tools"/* 2>/dev/null | sort -V | tail -n 1 || true)"
  fi
fi
if [ -z "$BT" ] || [ ! -x "$BT/aapt2" ]; then
  echo "ERROR: 未找到可用的 build-tools（需要包含 aapt2/d8/zipalign/apksigner）。" >&2
  exit 1
fi

# 3. 查找 android.jar（优先 android-34）
PLAT="${ANDROID_PLATFORM_JAR:-}"
if [ -z "$PLAT" ]; then
  if [ -f "$SDK/platforms/android-34/android.jar" ]; then
    PLAT="$SDK/platforms/android-34/android.jar"
  else
    PLAT="$(ls "$SDK/platforms"/android-*/android.jar 2>/dev/null | sort -V | tail -n 1 || true)"
  fi
fi
if [ -z "$PLAT" ] || [ ! -f "$PLAT" ]; then
  echo "ERROR: 未找到 platforms/android-*/android.jar，请先安装 Android SDK Platform 34。" >&2
  exit 1
fi

# 4. 查找 JDK（重要：JDK 21+ 编译产物配合 build-tools 34 的 d8 会触发 InnerClasses NPE，优先自动选 JDK 17）
detect_java_major() {
  local jc="$1"
  "$jc" -version 2>&1 | awk '{print $2}' | cut -d. -f1 || echo "0"
}

find_jdk17() {
  if command -v /usr/libexec/java_home >/dev/null 2>&1; then
    local mac_jdk17
    mac_jdk17="$(/usr/libexec/java_home -v 17 2>/dev/null || true)"
    if [ -n "$mac_jdk17" ] && [ -x "$mac_jdk17/bin/javac" ]; then
      echo "$mac_jdk17"
      return 0
    fi
  fi
  for cand in \
    "$HOME/.local/opt/jdk17/Contents/Home" \
    "/Library/Java/JavaVirtualMachines/temurin-17.jdk/Contents/Home" \
    "/Library/Java/JavaVirtualMachines/zulu-17.jdk/Contents/Home" \
    "/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home" \
    "/usr/lib/jvm/java-17-openjdk-amd64" \
    "/usr/lib/jvm/java-17-openjdk"; do
    if [ -x "$cand/bin/javac" ]; then
      echo "$cand"
      return 0
    fi
  done
  return 1
}

if [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/javac" ]; then
  export PATH="$JAVA_HOME/bin:$PATH"
fi

CUR_VER="0"
if command -v javac >/dev/null 2>&1; then
  CUR_VER="$(detect_java_major javac)"
fi

if [ "$CUR_VER" -eq 0 ] || { [ "$CUR_VER" -ge 21 ] && [[ "$BT" == *"/34."* ]] && [ "${FORCE_JDK:-0}" != "1" ]; }; then
  JDK17="$(find_jdk17 || true)"
  if [ -n "$JDK17" ]; then
    export JAVA_HOME="$JDK17"
    export PATH="$JAVA_HOME/bin:$PATH"
  fi
fi

if ! command -v javac >/dev/null 2>&1; then
  echo "ERROR: 未找到 javac，请安装 JDK 17 并设置 JAVA_HOME。" >&2
  exit 1
fi

JAVA_VER="$(detect_java_major javac)"
if [ "${JAVA_VER:-0}" -ge 21 ] && [[ "$BT" == *"/34."* ]]; then
  echo "WARNING: 检测到 JDK $JAVA_VER + build-tools 34，d8 可能在 InnerClasses 上报错；请安装 JDK 17 并设置 JAVA_HOME。" >&2
fi

LIBS="libs/core-3.5.3.jar"
if [ ! -f "$LIBS" ]; then
  echo "ERROR: 缺少 $LIBS（ZXing core-3.5.3.jar）。" >&2
  exit 1
fi

# 签名配置（默认生成本地调试 keystore，切勿提交到 Git）
KEYSTORE_PATH="${KEYSTORE_PATH:-keystore/debug.jks}"
KEY_ALIAS="${KEY_ALIAS:-androiddebugkey}"
KEYSTORE_PASS="${KEYSTORE_PASS:-android}"
KEY_PASS="${KEY_PASS:-android}"

rm -rf build
mkdir -p build/classes build/dex "$(dirname "$KEYSTORE_PATH")"

echo "[1/6] 打包资源与清单 (SDK=$SDK)"
"$BT/aapt2" link -o build/base.apk -I "$PLAT" \
  --manifest AndroidManifest.xml -A assets \
  --min-sdk-version 26 --target-sdk-version 34 \
  --version-code 3 --version-name 3.1

echo "[2/6] 编译 Java (javac $(javac -version 2>&1))"
javac -nowarn -source 11 -target 11 -classpath "$PLAT:$LIBS" -d build/classes \
  $(find src -name '*.java')

echo "[3/6] 打包 DEX (含 ZXing)"
"$BT/d8" --lib "$PLAT" --min-api 26 --output build/dex \
  $(find build/classes -name '*.class') "$LIBS"

echo "[4/6] 写入 classes.dex"
( cd build/dex && zip -q ../base.apk classes.dex )

echo "[5/6] zipalign 对齐"
"$BT/zipalign" -f 4 build/base.apk build/aligned.apk

echo "[6/6] 签名 APK"
if [ ! -f "$KEYSTORE_PATH" ]; then
  keytool -genkeypair -keystore "$KEYSTORE_PATH" -alias "$KEY_ALIAS" \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass "$KEYSTORE_PASS" -keypass "$KEY_PASS" \
    -dname "CN=Android Debug,O=Android,C=US" >/dev/null 2>&1
fi
"$BT/apksigner" sign --ks "$KEYSTORE_PATH" --ks-pass "pass:$KEYSTORE_PASS" \
  --key-pass "pass:$KEY_PASS" --out build/wjauto.apk build/aligned.apk

echo "OK -> $(pwd)/build/wjauto.apk"
ls -la build/wjauto.apk
