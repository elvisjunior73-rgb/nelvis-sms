#!/usr/bin/env bash
# Builds the app without Gradle. Needs a JDK and the Android SDK (ANDROID_HOME). Usage: ./build-apk.sh [NELVIS_SMS.apk]
# Signs with $KEYSTORE / $KEYSTORE_PASSWORD, or creates a local key the first time. Keep that key: updates need the same one.
set -euo pipefail
cd "$(dirname "$0")"
: "${ANDROID_HOME:?set ANDROID_HOME}"
platform="$ANDROID_HOME/platforms/android-35/android.jar"
[ -f "$platform" ] || { echo "run: sdkmanager 'platforms;android-35' 'build-tools;35.0.0'"; exit 1; }
tools=$(ls -d "$ANDROID_HOME"/build-tools/3[5-9]* | sort -V | head -1)
out=$(realpath -m "${1:-NELVIS_SMS.apk}")
export KEYSTORE="${KEYSTORE:-$PWD/local.keystore}" KEYSTORE_PASSWORD="${KEYSTORE_PASSWORD:-nelvis-local}"
[ -f "$KEYSTORE" ] || keytool -genkeypair -keystore "$KEYSTORE" -storepass:env KEYSTORE_PASSWORD -alias sms -keyalg RSA -keysize 3072 -validity 10000 -dname "CN=NELVIS SMS"
tmp=$(mktemp -d); trap 'rm -rf "$tmp"' EXIT; mkdir "$tmp/classes" "$tmp/dex"
find src -name '*.java' -print0 | xargs -0 javac -encoding UTF-8 --release 8 -Xlint:-options -classpath "$platform" -d "$tmp/classes"
(cd "$tmp/classes" && zip -qr "$tmp/classes.jar" .)
"$tools/d8" --min-api 26 --lib "$platform" --output "$tmp/dex" "$tmp/classes.jar"
"$tools/aapt2" link -I "$platform" --manifest AndroidManifest.xml -o "$tmp/base.apk"
zip -qj "$tmp/base.apk" "$tmp/dex/classes.dex"
"$tools/zipalign" -f 4 "$tmp/base.apk" "$tmp/aligned.apk"
"$tools/apksigner" sign --ks "$KEYSTORE" --ks-pass env:KEYSTORE_PASSWORD --out "$out" "$tmp/aligned.apk"
"$tools/apksigner" verify "$out" && echo "$out"
