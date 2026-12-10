#!/usr/bin/env bash
# Compile l'APK sans Gradle (Git Bash). Resultat : out/MaMeteo.apk
set -euo pipefail
cd "$(dirname "$0")"
SDK="$(cygpath -m "${ANDROID_HOME:-$LOCALAPPDATA/Android/Sdk}")"
BT="$SDK/build-tools/35.0.0"
JAR="$SDK/platforms/android-34/android.jar"

rm -rf out/apk && mkdir -p out/apk/gen out/apk/classes out/apk/dex
# Une seule faute dans le script de la page la bloque entierement : le verifier avant de compiler.
sed -n '/^<script>$/,/^<\/script>$/p' assets/index.html | sed '1d;$d' > out/apk/page.js
[ -s out/apk/page.js ] && node --check out/apk/page.js
"$BT/aapt2" compile --dir res -o out/apk/res.zip
"$BT/aapt2" link -I "$JAR" --manifest AndroidManifest.xml --java out/apk/gen -A assets \
  --min-sdk-version 30 --target-sdk-version 34 -o out/apk/unsigned.apk out/apk/res.zip
javac -encoding utf-8 --release 11 -Xlint:-options -classpath "$JAR" -d out/apk/classes \
  $(find src out/apk/gen -name '*.java')
"$BT/d8.bat" --min-api 30 --lib "$JAR" --output out/apk/dex $(find out/apk/classes -name '*.class')
(cd out/apk/dex && jar uf ../unsigned.apk classes.dex)
"$BT/zipalign" -f -p 4 out/apk/unsigned.apk out/apk/aligned.apk

# Cle de signature locale : a conserver pour pouvoir installer les mises a jour par-dessus.
[ -f meteo.keystore ] || keytool -genkeypair -keystore meteo.keystore -alias meteo -keyalg RSA \
  -keysize 2048 -validity 10000 -storepass android -keypass android -dname "CN=Ma Meteo"
"$BT/apksigner.bat" sign --ks meteo.keystore --ks-pass pass:android --out out/MaMeteo.apk out/apk/aligned.apk
"$BT/apksigner.bat" verify out/MaMeteo.apk
echo "OK : out/MaMeteo.apk"
