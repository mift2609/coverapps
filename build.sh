#!/bin/bash
set -e
cd "$(dirname "$0")"
export JAVA_HOME="$HOME/.local/opt/jdk21"
export PATH="$JAVA_HOME/bin:$PATH"
SDK="$HOME/.local/opt/android-sdk"
BT="$SDK/build-tools/35.0.0"
PLAT="$SDK/platforms/android-35/android.jar"
rm -rf build/classes build/dex build/gen
mkdir -p build/classes build/dex build/gen
"$BT/aapt2" compile --dir res -o build/res.zip
"$BT/aapt2" link -o build/base.apk -I "$PLAT" --manifest AndroidManifest.xml build/res.zip --java build/gen --min-sdk-version 26 --target-sdk-version 35
javac -source 1.8 -target 1.8 -classpath "$PLAT" -d build/classes $(find src build/gen -name "*.java")
"$BT/d8" --lib "$PLAT" --output build/dex $(find build/classes -name "*.class")
(cd build/dex && zip -q ../base.apk classes.dex)
"$BT/zipalign" -f 4 build/base.apk build/aligned.apk
"$BT/apksigner" sign --ks debug.keystore --ks-pass pass:android --key-pass pass:android --out build/CoverApps.apk build/aligned.apk
echo "BUILD OK build/CoverApps.apk"
if [ "$1" = "install" ]; then adb install -r build/CoverApps.apk; fi
