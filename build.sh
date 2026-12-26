#!/bin/bash
# Потрібні: JDK 17+, aapt2, zipalign, apksigner; ANDROID_JAR — android.jar (API 36), R8_JAR — r8.jar,
# KEYSTORE — файл ключа підпису (типово key/plum.p12, до репозиторію не входить), KEY_PASS — пароль до нього,
# RES_JAR — android.jar, ресурси якого читає ваш aapt2 (зазвичай той самий ANDROID_JAR).
set -euo pipefail
cd "$(dirname "$0")"
: "${ANDROID_JAR:?}" "${R8_JAR:?}" "${KEY_PASS:?пароль сховища ключів}"
rm -rf build; mkdir -p build/classes build/dex
javac -nowarn -source 17 -target 17 -encoding UTF-8 -cp "$ANDROID_JAR" -d build/classes java/ua/helloplum/*.java
java -cp "$R8_JAR" com.android.tools.r8.D8 --release --min-api 34 --lib "$ANDROID_JAR" --output build/dex $(find build/classes -name '*.class')
aapt2 compile --dir res -o build/res.zip
aapt2 link --manifest AndroidManifest.xml -A assets -I "${RES_JAR:-$ANDROID_JAR}" -o build/raw.apk build/res.zip
(cd build/dex && zip -q ../raw.apk classes.dex)
zipalign -f 4 build/raw.apk build/aligned.apk
apksigner sign --ks "${KEYSTORE:-key/plum.p12}" --ks-key-alias plum --ks-pass env:KEY_PASS --out HelloPlum-2.2.apk build/aligned.apk
apksigner verify --verbose HelloPlum-2.2.apk | head -5
