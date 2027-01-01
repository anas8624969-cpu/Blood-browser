#!/bin/sh
# Builds out/BloodBrowser.apk with plain Android SDK tools (no Gradle):
# aapt2 -> javac -> d8 -> zip -> zipalign -> apksigner.
# On an arm64 build host the x86-64 aapt2/zipalign from build-tools run under qemu-x86_64.
set -eu
HERE=$(cd "$(dirname "$0")" && pwd)
SDK=${ANDROID_SDK:-$HOME/sdk}
BT=$SDK/build-tools/34.0.0
JAR=$SDK/platforms/android-34/android.jar
# D8 from build-tools 34.0.0 (8.2.2-dev) crashes on these classes; 35.0.1 (same official repo) works.
D8JAR=$SDK/build-tools/35.0.1/lib/d8.jar
RUN=""
case "$(uname -m)" in aarch64|arm64) RUN="qemu-x86_64" ;; esac
APP=$HERE/app
B=$HERE/build
OUT=$HERE/out
rm -rf "$B"; mkdir -p "$B/res" "$B/classes" "$B/dex" "$B/apk/lib/arm64-v8a" "$OUT"

test -x "$APP/jniLibs/arm64-v8a/libbloodbrowser.so" || chmod +x "$APP/jniLibs/arm64-v8a/libbloodbrowser.so"

# 1. resources + manifest
$RUN "$BT/aapt2" compile --dir "$APP/res" -o "$B/res/compiled.zip"
$RUN "$BT/aapt2" link -o "$B/base.apk" -I "$JAR" --manifest "$APP/AndroidManifest.xml" \
    --min-sdk-version 28 --target-sdk-version 34 --version-code 1014 --version-name 0.1.14 \
    --java "$B/gen" "$B/res/compiled.zip"

# 2. Java -> class -> dex
find "$APP/src" "$B/gen" -name '*.java' > "$B/sources.txt"
javac -J-Xmx512m --release 8 -encoding UTF-8 -Xlint:-options -classpath "$JAR" -d "$B/classes" @"$B/sources.txt"
java -Xmx1g -cp "$D8JAR" com.android.tools.r8.D8 --release --min-api 28 --lib "$JAR" \
    --output "$B/dex" $(find "$B/classes" -name '*.class')

# 3. assemble: native libs stored uncompressed (extractNativeLibs=true still extracts them)
cp "$B/base.apk" "$B/unaligned.apk"
cp "$B/dex/classes.dex" "$B/apk/classes.dex"
cp "$APP/jniLibs/arm64-v8a/"*.so "$B/apk/lib/arm64-v8a/"
(cd "$B/apk" && zip -q -X "$B/unaligned.apk" classes.dex && zip -q -X -0 "$B/unaligned.apk" lib/arm64-v8a/*.so)
$RUN "$BT/zipalign" -f -p 4 "$B/unaligned.apk" "$B/aligned.apk"

# 4. sign with the project keystore (created once; password kept in keystore/ only)
KS=$HERE/keystore/release.jks
PW=$HERE/keystore/password.txt
if [ ! -f "$KS" ]; then
    mkdir -p "$HERE/keystore"; chmod 700 "$HERE/keystore"
    head -c 24 /dev/urandom | od -An -tx1 | tr -d ' \n' > "$PW"; echo >> "$PW"; chmod 600 "$PW"
    keytool -genkeypair -keystore "$KS" -storetype PKCS12 -alias bloodbrowser -keyalg RSA -keysize 3072 \
        -validity 10000 -dname "CN=Blood Browser (personal build)" \
        -storepass:file "$PW" -keypass:file "$PW" >/dev/null 2>&1
fi
java -Xmx512m -jar "$BT/lib/apksigner.jar" sign --ks "$KS" --ks-key-alias bloodbrowser \
    --ks-pass "file:$PW" --min-sdk-version 28 \
    --out "$OUT/BloodBrowser.apk" "$B/aligned.apk"
java -Xmx512m -jar "$BT/lib/apksigner.jar" verify --verbose --print-certs "$OUT/BloodBrowser.apk"
$RUN "$BT/aapt2" dump badging "$OUT/BloodBrowser.apk"
sha256sum "$OUT/BloodBrowser.apk"
