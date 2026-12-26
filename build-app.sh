#!/usr/bin/env bash
# 多聚K歌 独立 APK 构建：aapt2 -> javac -> d8 -> 分 ABI 组装 -> zipalign -> apksigner
# 版本号/versionCode 由 version.txt 与 GITHUB_RUN_NUMBER 决定，沿用 cwktv 原签名密钥。
set -euo pipefail
ROOT="$(cd "$(dirname "$0")" && pwd)"
APP="$ROOT/app/src/main"
SDK="${ANDROID_HOME:-/usr/lib/android-sdk}"
BT="$SDK/build-tools/35.0.0"
AJ="$SDK/platforms/android-35/android.jar"
if [ -f "$ROOT/deps/ex_so.aar" ]; then DEPS="$ROOT/deps"; else DEPS="$ROOT/build/deps"; fi
WORK="$ROOT/build/out"
GEN="$ROOT/build/gen"
if [ -f "$ROOT/signing/kj.keystore" ]; then KS="$ROOT/signing/kj.keystore"; else KS="$ROOT/build/kj.keystore"; fi
KSPASS="${CWKTV_STORE_PASSWORD:-duojuktv2026}"
KEYPASS="${CWKTV_KEY_PASSWORD:-duojuktv2026}"

# 读取版本基线（version.txt）
VERSION_NAME_BASE="0.3.1"
VERSION_CODE_BASE=500
if [ -f "$ROOT/version.txt" ]; then
  while IFS='=' read -r k v; do
    case "$k" in ""|\#*) continue ;; esac
    v="${v%$'\r'}"
    case "$k" in
      VERSION_NAME_BASE) VERSION_NAME_BASE="$v" ;;
      VERSION_CODE) VERSION_CODE_BASE="$v" ;;
    esac
  done < "$ROOT/version.txt"
fi
RUN_NO="${GITHUB_RUN_NUMBER:-0}"
CODE_TOTAL=$((VERSION_CODE_BASE + RUN_NO))
export VERSION_CODE_TOTAL="$CODE_TOTAL"
export VERSION_NAME="$VERSION_NAME_BASE"

rm -rf "$WORK" "$GEN"
mkdir -p "$WORK" "$GEN"

echo "[1/7] aapt2 编译资源"
aapt2 compile --dir "$APP/res" -o "$WORK/res.zip"

echo "[2/7] 编译 Java 源码"
find "$APP/java" -name '*.java' > "$WORK/sources.txt"
mkdir -p "$WORK/classes"
mkdir -p "$WORK/ijkjar"
(cd "$WORK/ijkjar" && unzip -o -q "$DEPS/ijkplayer-java-0.0.16.aar" classes.jar)
CP="$AJ:$DEPS/core-3.5.3.jar:$DEPS/gson-2.13.2.jar:$DEPS/jlayer-1.0.1.4.jar:$WORK/ijkjar/classes.jar"
javac -encoding UTF-8 -source 17 -target 17 -nowarn -cp "$CP" -d "$WORK/classes" @"$WORK/sources.txt"
(cd "$WORK/classes" && jar cf "$WORK/classes.jar" .)

echo "[3/7] d8 转 dex"
d8 --release --min-api 26 --lib "$AJ" --output "$WORK" \
  "$WORK/classes.jar" "$DEPS/core-3.5.3.jar" "$DEPS/gson-2.13.2.jar" \
  "$DEPS/jlayer-1.0.1.4.jar" "$WORK/ijkjar/classes.jar"

echo "[4/7] 解出原生 so"
mkdir -p "$WORK/so"
(cd "$WORK/so" && unzip -o -q "$DEPS/ex_so.aar" \
  'jni/arm64-v8a/*' 'jni/armeabi-v7a/*')

assemble() {
  local abi="$1" tag="$2" abi_code="$3"
  local vcode=$((CODE_TOTAL * 10 + abi_code))
  local outname="duojuktv-v${VERSION_NAME_BASE}-${tag}.apk"
  local dir="$WORK/pkg-$tag"
  mkdir -p "$dir"
  echo "[5/7] aapt2 link + 组装 $tag (versionCode=$vcode)"
  aapt2 link -I "$AJ" --manifest "$APP/AndroidManifest.xml" \
    -A "$APP/assets" --java "$GEN" \
    --min-sdk-version 26 --target-sdk-version 35 \
    --version-code "$vcode" --version-name "$VERSION_NAME_BASE" \
    -o "$dir/base.apk" "$WORK/res.zip"
  cp -r "$WORK/classes.dex" "$dir/classes.dex"
  mkdir -p "$dir/lib/$abi"
  cp "$WORK/so/jni/$abi/"*.so "$dir/lib/$abi/"
  python3 - "$dir" "$dir/unsigned.apk" <<'PY'
import sys, os, zipfile
pkg, out = sys.argv[1], sys.argv[2]
with zipfile.ZipFile(out, 'w') as z:
    for base in ('base.apk',):
        with zipfile.ZipFile(os.path.join(pkg, base)) as src:
            for it in src.infolist():
                if it.filename in ('AndroidManifest.xml',) or it.filename.startswith('res/') or it.filename.startswith('assets/') or it.filename == 'resources.arsc':
                    z.writestr(it, src.read(it.filename))
    def add(path, arc, comp=zipfile.ZIP_DEFLATED):
        with open(path, 'rb') as f:
            z.writestr(arc, f.read(), compress_type=comp)
    add(os.path.join(pkg, 'classes.dex'), 'classes.dex')
    for root, _, files in os.walk(os.path.join(pkg, 'lib')):
        for f in files:
            full = os.path.join(root, f)
            arc = os.path.relpath(full, pkg)
            add(full, arc, zipfile.ZIP_STORED)
PY
  zipalign -f -p 4 "$dir/unsigned.apk" "$dir/aligned.apk"
  apksigner sign --ks "$KS" --ks-key-alias duojuktv --ks-pass "pass:$KSPASS" --key-pass "pass:$KEYPASS" \
    --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true \
    --out "$dir/signed.apk" "$dir/aligned.apk"
  apksigner verify --print-certs "$dir/signed.apk" | head -5
  cp "$dir/signed.apk" "$ROOT/$outname"
}

assemble arm64-v8a arm64 2
assemble armeabi-v7a armv7a 1

echo "[6/7] 校验"
for f in "$ROOT"/duojuktv-v*.apk; do
  echo "== $f $(stat -c%s "$f")"
  aapt2 dump badging "$f" | head -4
  unzip -l "$f" | grep -E 'lib/|classes.dex' | head -8
done

echo "[7/7] 完成，版本 ${VERSION_NAME_BASE} (code ${CODE_TOTAL})"
