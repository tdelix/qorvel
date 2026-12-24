#!/usr/bin/env bash
# Builds assets/update/other-key.apk for ApkInspectorInstrumentedTest: an empty APK of the
# app's package, versionCode 1, signed by a throwaway key generated here and deleted on exit. Only the
# signed APK is kept; its certificate is public and signs nothing else.
# Usage: make-other-key-apk.sh  (ANDROID_HOME or ~/Android/Sdk, build-tools 36.1.0, platform android-36)
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
sdk="${ANDROID_HOME:-$HOME/Android/Sdk}"
tools="$sdk/build-tools/36.1.0"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

"$tools/aapt2" link --manifest "$here/AndroidManifest.xml" -I "$sdk/platforms/android-36/android.jar" -o "$work/unsigned.apk"
"$tools/zipalign" -f 4 "$work/unsigned.apk" "$work/aligned.apk"
pass="$(head -c 24 /dev/urandom | base64 | tr -dc 'A-Za-z0-9')"
keytool -genkeypair -keystore "$work/key.p12" -storetype PKCS12 -storepass "$pass" -keypass "$pass" \
  -alias other -keyalg RSA -keysize 2048 -validity 36500 -dname "CN=QorveL test other key" >/dev/null 2>&1
# v1 and v2 (no v3: no rotation; no v4 .idsig file); Android 7 verifies the v2 one.
"$tools/apksigner" sign --ks "$work/key.p12" --ks-pass "pass:$pass" --ks-key-alias other \
  --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled false --v4-signing-enabled false --min-sdk-version 24 \
  --out "$here/../assets/update/other-key.apk" "$work/aligned.apk"
"$tools/apksigner" verify --min-sdk-version 24 "$here/../assets/update/other-key.apk"
