#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
ROOT="$PWD"
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
TOOLS="$SDK/build-tools/36.0.0"
PLATFORM="$SDK/platforms/android-36/android.jar"
KEY="${DR_KEYSTORE:?请指定签名密钥文件 DR_KEYSTORE 的绝对路径}"
PASS="${DR_STORE_PASS_FILE:?请指定签名口令文件 DR_STORE_PASS_FILE 的绝对路径}"
ALIAS="${DR_KEY_ALIAS:-patient}"
SRC="$ROOT/app/src/main"
PKG=cn.dongruan.his.patient
APP="$ROOT/build/patient-1.0.0.apk"
[[ -x "$TOOLS/aapt2" && -r "$PLATFORM" && -r "$KEY" && -r "$PASS" ]] || {
  echo '请检查 Android SDK 36、Build Tools 36.0.0 和签名文件' >&2
  exit 1
}
mkdir -p "$ROOT/build"
TMP=$(mktemp -d "$ROOT/build/compile.XXXXXXXX")
trap 'rm -rf -- "$TMP"' EXIT
mkdir -p "$TMP/classes" "$TMP/dex" "$TMP/gen" "$TMP/check"
(
  cd "$ROOT/../web"
  if [[ ! -x node_modules/.bin/vue-tsc ]]; then
    echo '请先在 web 目录中执行 npm ci' >&2
    exit 1
  fi
  node_modules/.bin/vue-tsc -p tsconfig.patient.json --noEmit
  node --test "$ROOT/tests/patient-app.test.mjs"
  node_modules/.bin/vite build --config vite.patient.config.ts --mode patient-app
)
javac -encoding UTF-8 -d "$TMP/check" \
  "$SRC/java/cn/dongruan/his/patient/EndpointPolicy.java" \
  "$SRC/java/cn/dongruan/his/patient/PatientExport.java" "$ROOT/tests/"*.java
java -cp "$TMP/check" cn.dongruan.his.patient.EndpointPolicyTest
java -cp "$TMP/check" cn.dongruan.his.patient.PatientExportTest
cp "$ROOT/../LICENSE" "$ROOT/../NOTICE" "$ROOT/build/site/"
"$TOOLS/aapt2" compile --dir "$SRC/res" -o "$TMP/resources.zip"
"$TOOLS/aapt2" link --manifest "$SRC/AndroidManifest.xml" -I "$PLATFORM" \
  --java "$TMP/gen" -A "$ROOT/build/site" -o "$TMP/base.apk" "$TMP/resources.zip"
javac -encoding UTF-8 -source 8 -target 8 -bootclasspath "$PLATFORM" \
  -cp "$TOOLS/core-lambda-stubs.jar" -d "$TMP/classes" \
  "$SRC/java/cn/dongruan/his/patient/"*.java "$TMP/gen/cn/dongruan/his/patient/R.java"
jar cf "$TMP/java.jar" -C "$TMP/classes" .
"$TOOLS/d8" --release --min-api 26 --lib "$PLATFORM" --output "$TMP/dex" "$TMP/java.jar"
(cd "$TMP/dex" && zip -q "$TMP/base.apk" classes.dex)
"$TOOLS/zipalign" -f 4 "$TMP/base.apk" "$TMP/aligned.apk"
"$TOOLS/apksigner" sign --ks "$KEY" --ks-key-alias "$ALIAS" \
  --ks-pass "file:$PASS" --v4-signing-enabled false \
  --out "$TMP/signed.apk" "$TMP/aligned.apk"
"$TOOLS/apksigner" verify --verbose "$TMP/signed.apk"
"$TOOLS/zipalign" -c 4 "$TMP/signed.apk"
"$TOOLS/aapt2" dump permissions "$TMP/signed.apk" > "$TMP/permissions"
grep -q "android.permission.INTERNET" "$TMP/permissions"
[[ $(grep -c 'uses-permission' "$TMP/permissions") -eq 1 ]]
mv "$TMP/signed.apk" "$APP"
echo "$APP"
