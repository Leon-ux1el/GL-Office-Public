#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
sdk=${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}
: "${sdk:?Set ANDROID_SDK_ROOT to Android SDK with platform 35 and build-tools 35.0.0}"
: "${OFFICE_KEYSTORE:?Set OFFICE_KEYSTORE to your PKCS12 signing key}"
: "${OFFICE_SIGN_PASSWORD:?Set OFFICE_SIGN_PASSWORD to the signing password}"
tool="$sdk/build-tools/35.0.0"
android="$sdk/platforms/android-35/android.jar"
src=app/src/main
out=build
mkdir -p "$out"
rm -rf "$out/classes" "$out/dex" "$out/package"
mkdir -p "$out/classes" "$out/dex" "$out/package"
"$tool/aapt2" compile --dir "$src/res" -o "$out/res.zip"
manifest="$src/AndroidManifest.xml"
variant=()
if [[ ${OFFICE_PREVIEW:-0} == 1 ]]; then
  variant=(--rename-manifest-package gl.office.preview)
  sed 's/android:label="GL Office"/android:label="GL Office"/' "$src/AndroidManifest.xml" > "$out/preview-manifest.xml"
  manifest="$out/preview-manifest.xml"
fi
"$tool/aapt2" link "${variant[@]}" -o "$out/base.apk" --manifest "$manifest" -I "$android" -A "$src/assets" "$out/res.zip"
mapfile -t sources < <(find "$src/java" -name '*.java')
java -m jdk.compiler/com.sun.tools.javac.Main -source 8 -target 8 -encoding UTF-8 -cp "$android" -d "$out/classes" "${sources[@]}"
(cd "$out/classes" && zip -qr ../classes.jar .)
"$tool/d8" --lib "$android" --min-api 24 --output "$out/dex" "$out/classes.jar"
cp "$out/base.apk" "$out/package/unsigned.apk"
(cd "$out/dex" && zip -q ../package/unsigned.apk classes*.dex)
"$tool/zipalign" -f 4 "$out/package/unsigned.apk" "$out/package/aligned.apk"
"$tool/apksigner" sign --ks "$OFFICE_KEYSTORE" --ks-key-alias gl-office --ks-pass env:OFFICE_SIGN_PASSWORD --out "$out/GL_Office_0.1.10.apk" "$out/package/aligned.apk"
"$tool/apksigner" verify --verbose "$out/GL_Office_0.1.10.apk"
