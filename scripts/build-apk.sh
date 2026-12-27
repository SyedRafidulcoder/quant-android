#!/usr/bin/env bash
# Builds Quant.apk with the Android SDK command line tools (no Gradle).
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SDK="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-/opt/android-sdk}}"
BT="$(ls -d "$SDK"/build-tools/* 2>/dev/null | sort -V | tail -1 || true)"
export PATH="${BT:+$BT:}$PATH"
JAR="$(ls "$SDK"/platforms/*/android.jar 2>/dev/null | sort -V | tail -1 || true)"
[[ -n "$JAR" ]] || JAR="$(ls /usr/lib/android-sdk/platforms/*/android.jar 2>/dev/null | sort -V | tail -1 || true)"
[[ -f "$JAR" ]] || { echo "android.jar not found, set ANDROID_HOME" >&2; exit 1; }

W="$(mktemp -d)"; trap 'rm -rf "$W"' EXIT
mkdir "$W/classes"
aapt2 compile --dir "$ROOT/android/res" -o "$W/res.zip"
aapt2 link --java "$W/gen" -I "$JAR" --manifest "$ROOT/android/AndroidManifest.xml" -A "$ROOT/android/assets" -o "$W/unsigned.apk" "$W/res.zip"
javac --release 8 -cp "$JAR" -d "$W/classes" $(find "$ROOT/android/src" "$W/gen" -name '*.java')
if command -v d8 >/dev/null; then
  d8 --min-api 24 --lib "$JAR" --output "$W" $(find "$W/classes" -name '*.class')
else
  dalvik-exchange --dex --output="$W/classes.dex" "$W/classes"
fi
zip -j -q "$W/unsigned.apk" "$W/classes.dex"
zipalign -f -p 4 "$W/unsigned.apk" "$W/aligned.apk"

KS="${ANDROID_KEYSTORE:-$ROOT/android/quant.keystore}"
PASS="${ANDROID_KEYSTORE_PASS:-quantapp}"
[[ -f "$KS" ]] || keytool -genkeypair -keystore "$KS" -storepass "$PASS" -keypass "$PASS" -alias quant \
  -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=QUANT" >/dev/null 2>&1
apksigner sign --v4-signing-enabled false --ks "$KS" --ks-pass "pass:$PASS" --ks-key-alias quant \
  --out "$ROOT/Quant.apk" "$W/aligned.apk"
apksigner verify "$ROOT/Quant.apk"
M="$ROOT/android/AndroidManifest.xml"
CODE="$(sed -n 's/.*android:versionCode="\([0-9]*\)".*/\1/p' "$M")"
NAME="$(sed -n 's/.*android:versionName="\([^"]*\)".*/\1/p' "$M")"
printf '{"versionCode":%s,"versionName":"%s","sha256":"%s"}\n' \
  "$CODE" "$NAME" "$(sha256sum "$ROOT/Quant.apk" | cut -d' ' -f1)" > "$ROOT/version.json"
echo "Built $ROOT/Quant.apk and version.json"
