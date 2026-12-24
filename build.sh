#!/usr/bin/env bash
# Build sem Gradle: aapt2 -> javac -> d8 -> zipalign -> apksigner.
# Requer JDK 17 e Android SDK (build-tools 34 + platform android-34).
set -euo pipefail
cd "$(dirname "$0")"

TOOLCHAIN="${TOOLCHAIN:-$HOME/workspace/android-toolchain}"
export JAVA_HOME="${JAVA_HOME:-$TOOLCHAIN/jdk-17}"
export PATH="$JAVA_HOME/bin:$PATH"
BT="${BUILD_TOOLS:-$TOOLCHAIN/sdk/build-tools/34.0.0}"
ANDROID_JAR="${ANDROID_JAR:-$TOOLCHAIN/sdk/platforms/android-34/android.jar}"
SAIDA="${SAIDA:-$HOME/workspace/your_files/Nao-Faca-Barulho-0.5.3.apk}"
KEYSTORE="${NFB_KEYSTORE:-$HOME/workspace/.keys/nao-faca-barulho.keystore}"
PASS_FILE="${NFB_KEYSTORE_PASS_FILE:-$HOME/workspace/.keys/nao-faca-barulho-keystore.pass}"

mkdir -p build/gen build/classes build/dex "$(dirname "$KEYSTORE")"

"$BT/aapt2" compile --dir res -o build/res.zip
"$BT/aapt2" link -o build/base.apk \
  -I "$ANDROID_JAR" \
  --manifest AndroidManifest.xml \
  -A assets \
  --java build/gen \
  -0 arsc \
  build/res.zip

find src build/gen -name '*.java' > build/fontes.txt
javac -encoding UTF-8 -source 8 -target 8 \
  -cp "$ANDROID_JAR" \
  -d build/classes @build/fontes.txt

"$BT/d8" --release --min-api 26 --lib "$ANDROID_JAR" \
  --output build/dex \
  $(find build/classes -name '*.class')

cp build/base.apk build/sem-assinatura.apk
(cd build/dex && zip -q ../sem-assinatura.apk classes.dex)
"$BT/zipalign" -p -f 4 build/sem-assinatura.apk build/alinhado.apk

if [ ! -f "$KEYSTORE" ]; then
  if [ ! -f "$PASS_FILE" ]; then
    python3 -c "import secrets; print(secrets.token_urlsafe(24))" > "$PASS_FILE"
    chmod 600 "$PASS_FILE"
  fi
  keytool -genkeypair -keystore "$KEYSTORE" \
    -storepass "$(cat "$PASS_FILE")" -keypass "$(cat "$PASS_FILE")" \
    -alias naofacabarulho -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Nao Faca Barulho, O=Davi Damasceno, C=BR"
  chmod 600 "$KEYSTORE"
fi

mkdir -p "$(dirname "$SAIDA")"
"$BT/apksigner" sign --ks "$KEYSTORE" \
  --ks-pass "pass:$(cat "$PASS_FILE")" --key-pass "pass:$(cat "$PASS_FILE")" \
  --v1-signing-enabled false --v2-signing-enabled true --v3-signing-enabled true \
  --out "$SAIDA" build/alinhado.apk

echo "APK gerado: $SAIDA"
"$BT/apksigner" verify --verbose --print-certs "$SAIDA" | sed -n '1,10p'
"$BT/zipalign" -c -p 4 "$SAIDA" && echo "zipalign OK"
unzip -v "$SAIDA" | grep -E "resources.arsc|classes.dex" || true
"$BT/aapt2" dump badging "$SAIDA" | sed -n '1,5p'
ls -lh "$SAIDA"
sha256sum "$SAIDA"
