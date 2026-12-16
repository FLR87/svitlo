#!/usr/bin/env bash
# Збирає й підписує APK без Gradle. Потрібні ANDROID_HOME і VERSION. SIGN_KEY: приватний ключ одним рядком base64.
set -euo pipefail
cd "$(dirname "$0")"
BT=$(ls -d "$ANDROID_HOME"/build-tools/* | grep -E '/[0-9.]+$' | sort -V | tail -1)
PL=$(ls -d "$ANDROID_HOME"/platforms/android-* | grep -E 'android-[0-9]+$' | sort -V | tail -1)
echo "Інструменти: $BT, $PL"
rm -rf out && mkdir -p out/gen out/cls out/assets
cp ../index.html out/assets/
"$BT/aapt2" compile --dir res -o out/res.zip
"$BT/aapt2" link -o out/base.apk -I "$PL/android.jar" --manifest AndroidManifest.xml -A out/assets --java out/gen \
  --min-sdk-version 26 --target-sdk-version 34 --version-code "$VERSION" --version-name "1.$VERSION" out/res.zip
javac -encoding UTF-8 -Xlint:-options -source 11 -target 11 -classpath "$PL/android.jar" -d out/cls $(find src out/gen -name '*.java')
"$BT/d8" --release --min-api 26 --lib "$PL/android.jar" --output out $(find out/cls -name '*.class')
(cd out && zip -q base.apk classes.dex)
"$BT/zipalign" -f 4 out/base.apk out/aligned.apk
if [ -z "${SIGN_KEY:-}" ]; then echo "Код зібрався. Немає секрету SIGN_KEY, тому APK не підписано."; exit 0; fi
trap 'rm -f out/key.pk8' EXIT
printf %s "$SIGN_KEY" | base64 -d > out/key.pk8
"$BT/apksigner" sign --key out/key.pk8 --cert cert.pem --out out/svitlo.apk out/aligned.apk
"$BT/apksigner" verify --print-certs out/svitlo.apk
"$BT/aapt2" dump badging out/svitlo.apk | head -4
