#!/usr/bin/env bash
# 多聚K歌 独立 APK 构建：aapt2 -> javac -> d8 -> 分 ABI 组装 -> zipalign -> apksigner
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
KSPASS="duojuktv2026"
# 版本号：环境变量优先，其次 version.txt，最后默认值
if [ -f "$ROOT/version.txt" ]; then
  while IFS='=' read -r k v; do
    case "$k" in ""|\#*) continue ;; esac
    v="${v%$'\r'}"
    if [ -z "${!k:-}" ]; then export "$k=$v"; fi
  done < "$ROOT/version.txt"
fi
VERSION_NAME_BASE="${VERSION_NAME_BASE:-0.3.1}"
VERSION_CODE="${VERSION_CODE:-310}"

rm -rf "$WORK" "$GEN"
mkdir -p "$WORK" "$GEN"

echo "[1/7] aapt2 编译资源"
aapt2 compile --dir "$APP/res" -o "$WORK/res.zip"

echo "[2/7] 编译 Java 源码"
find "$APP/java" -name '*.java' > "$WORK/sources.txt"
mkdir -p "$WORK/classes"
# ijkplayer 的 classes.jar 先解出来
mkdir -p "$WORK/ijkjar"
(cd "$WORK/ijkjar" && unzip -o -q "$DEPS/ijkplayer-java-0.0.16.aar" classes.jar)
CP="$AJ:$DEPS/core-3.5.3.jar:$DEPS/gson-2.13.2.jar:$DEPS/jlayer-1.0.1.4.jar:$WORK/ijkjar/classes.jar:$DEPS/exo2-bundle-2.19.1.jar"
javac -encoding UTF-8 -source 17 -target 17 -nowarn -cp "$CP" -d "$WORK/classes" @"$WORK/sources.txt"
(cd "$WORK/classes" && jar cf "$WORK/classes.jar" .)

echo "[3/7] d8 转 dex"
EXO_JAR=""
if [ -f "$DEPS/exo2-bundle-2.19.1.jar" ]; then EXO_JAR="$DEPS/exo2-bundle-2.19.1.jar"; fi
d8 --release --min-api 26 --lib "$AJ" --output "$WORK" \
  "$WORK/classes.jar" "$DEPS/core-3.5.3.jar" "$DEPS/gson-2.13.2.jar" \
  "$DEPS/jlayer-1.0.1.4.jar" "$WORK/ijkjar/classes.jar" $EXO_JAR

echo "[4/7] 解出原生 so"
mkdir -p "$WORK/so"
(cd "$WORK/so" && unzip -o -q "$DEPS/ex_so.aar" \
  'jni/arm64-v8a/*' 'jni/armeabi-v7a/*')

assemble() {
  local abi="$1" tag="$2" vname="$3"
  local outname="多聚K歌-v${vname}.apk"
  local dir="$WORK/pkg-$tag"
  mkdir -p "$dir"
  echo "[5/7] aapt2 link + 组装 $tag"
  aapt2 link -I "$AJ" --manifest "$APP/AndroidManifest.xml" \
    -A "$APP/assets" --java "$GEN" \
    --min-sdk-version 26 --target-sdk-version 35 \
    --version-code "$VERSION_CODE" --version-name "$vname" \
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
  apksigner sign --ks "$KS" --ks-key-alias duojuktv --ks-pass "pass:$KSPASS" --key-pass "pass:$KSPASS" \
    --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true \
    --out "$dir/signed.apk" "$dir/aligned.apk"
  apksigner verify --print-certs "$dir/signed.apk" | head -5
  cp "$dir/signed.apk" "$ROOT/$outname"
}

assemble arm64-v8a arm64 "${VERSION_NAME_BASE}-arm64"
assemble armeabi-v7a armv7a "${VERSION_NAME_BASE}-armv7a"

echo "[6/7] 校验"
for f in "$ROOT"/多聚K歌-v*.apk; do
  echo "== $f $(stat -c%s "$f")"
  aapt2 dump badging "$f" | head -4
  unzip -l "$f" | grep -E 'lib/|classes.dex' | head -8
done

echo "[7/7] 打包源码"
