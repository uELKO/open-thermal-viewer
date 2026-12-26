#!/bin/bash
# Builds the APK without Gradle/Android Studio, using Debian/Ubuntu packages only:
#   apt install openjdk-21-jdk-headless aapt apksigner zipalign dalvik-exchange libandroid-23-java
# Signs with signing.properties if present, otherwise with a throwaway local debug key.
set -euo pipefail
cd "$(dirname "$0")"
PKG=io.github.uelko.openthermalviewer
VC=$(grep -oP 'versionCode \K\d+' app/build.gradle); VN=$(grep -oP 'versionName "\K[^"]+' app/build.gradle)
SDK=${ANDROID_JAR:-/usr/lib/android-sdk/platforms/android-23/android.jar}
B=build; rm -rf $B; mkdir -p $B/{classes,gen}
sed "s|<manifest |<manifest package=\"$PKG\" |" app/src/main/AndroidManifest.xml > $B/AndroidManifest.xml
aapt package -f -m -J $B/gen -M $B/AndroidManifest.xml -S app/src/main/res -I "$SDK" \
  --min-sdk-version 29 --target-sdk-version 34 --version-code "$VC" --version-name "$VN" -F $B/app.apk
javac -nowarn -Xlint:-options -source 8 -target 8 -encoding UTF-8 -bootclasspath "$SDK" -d $B/classes \
  $(find app/src/main/java $B/gen -name '*.java')
dalvik-exchange --dex --min-sdk-version=26 --output=$B/classes.dex $B/classes
(cd $B && aapt add app.apk classes.dex >/dev/null)
zipalign -f -p 4 $B/app.apk $B/aligned.apk
if [ -f signing.properties ]; then
  prop() { grep -oP "^$1=\K.*" signing.properties; }
  KS=$(prop storeFile); ALIAS=$(prop keyAlias); KEYPASS=$(prop keyPassword); STOREPASS=$(prop storePassword)
else
  KS=debug.keystore; ALIAS=androiddebugkey; KEYPASS=android; STOREPASS=android
  [ -f $KS ] || keytool -genkeypair -keystore $KS -storepass $STOREPASS -keypass $KEYPASS \
    -alias $ALIAS -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Android Debug"
fi
OUT=OpenThermalViewer-$VN.apk
KEYPASS=$KEYPASS STOREPASS=$STOREPASS apksigner sign --ks "$KS" --ks-key-alias "$ALIAS" --ks-pass env:STOREPASS \
  --key-pass env:KEYPASS --min-sdk-version 29 --out "$OUT" $B/aligned.apk
rm -f "$OUT.idsig"
apksigner verify --min-sdk-version 29 "$OUT" && echo "$OUT"
