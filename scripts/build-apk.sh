#!/usr/bin/env bash
# Builds a debug APK that installs over the previous one: same key, higher version code.
set -euo pipefail
cd "$(dirname "$0")/.."
key=signing/debug.keystore
[ -f "$key" ] || { echo "Missing $key. See signing/README.md" >&2; exit 1; }
old=$(sed -n 's/^aicam.versionCode=//p' gradle.properties); new=$((old + 1))
sed -i.bak "s/^aicam.versionCode=.*/aicam.versionCode=$new/" gradle.properties && rm gradle.properties.bak
restore() { sed -i.bak "s/^aicam.versionCode=.*/aicam.versionCode=$old/" gradle.properties && rm gradle.properties.bak; }
trap 'restore' ERR
./gradlew assembleDebug --console=plain -q
apk=app/build/outputs/apk/debug/app-debug.apk
signer=$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)/apksigner
cert=$("$signer" verify --print-certs "$apk" 2>/dev/null | sed -n 's/.*SHA-256 digest: //p' | head -1)
[ "$cert" = "$(cat signing/debug-cert.sha256)" ] || { echo "Signed with the wrong key: $cert" >&2; restore; exit 1; }
mkdir -p out && cp "$apk" "out/aicam-debug-$new.apk"
echo "out/aicam-debug-$new.apk"
