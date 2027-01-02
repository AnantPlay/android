#!/bin/sh
# Builds AnantPlay-TV-v<version>.apk and AnantPlay-Android-v<version>.apk with plain SDK tools (no Gradle).
# Needs: an Android SDK (platform 34 + build-tools), a JDK 17+, and the WARP helper built once with warp/build.sh (needs Go).
# Env: ANDROID_HOME, VERSION_NAME, VERSION_CODE, TEST_EXPORT=1 (emulator test build), DEBUG_TV=1 (TV and phone builds with web inspection, for a real device).
# TV: Android TV launcher + banner, remote navigation with the cursor on by default.  Android: phone/tablet launcher, touch.
set -e
SDK=${ANDROID_HOME:-$HOME/Library/Android/sdk}
BT=$(ls -d "$SDK"/build-tools/* | sort -V | tail -1)   # newest build-tools installed
JAR=$SDK/platforms/android-34/android.jar
LIBS=$(ls libs/*.jar | tr '\n' ':')
VERSION_CODE=${VERSION_CODE:-23901}
VERSION_NAME=${VERSION_NAME:-2.39.1}   # CI overrides both from the release tag
VERSION="--version-code $VERSION_CODE --version-name $VERSION_NAME"
cd "$(dirname "$0")"
rm -rf build && mkdir -p build/classes

# Release key, created once. Back up release.jks + release.pass: updates need the same key.
if [ ! -f release.jks ]; then
  (umask 077; openssl rand -hex 24 > release.pass)
  keytool -genkeypair -keystore release.jks -storetype PKCS12 -alias weblock -keyalg RSA -keysize 4096 \
    -validity 10000 -dname "CN=WebLock" -storepass "$(cat release.pass)" >/dev/null
  chmod 600 release.jks
fi

$BT/aapt2 compile --dir res -o build/res.zip
# Link once to generate R.java for the compiler, then once per flavor for the real packages
mkdir -p build/flavor-tv && echo tv > build/flavor-tv/flavor
$BT/aapt2 link -o build/r.apk -I "$JAR" --manifest AndroidManifest.xml build/res.zip -A assets -A build/flavor-tv --java build \
  --min-sdk-version 22 --target-sdk-version 34 $VERSION
javac -encoding UTF-8 -nowarn -Xlint:-options -source 8 -target 8 -bootclasspath "$JAR:$BT/core-lambda-stubs.jar" -classpath "$LIBS" \
  -d build/classes $(find src build/me -name '*.java')
# Android 5.1 (Fire OS 5) has no java.util.stream, java.time, CompletableFuture...: Google's backport goes into the APK (libs/desugar)
DS=libs/desugar
unzip -p $DS/desugar_jdk_libs_configuration-2.1.5.jar META-INF/desugar/d8/desugar.json > build/desugar.json
$BT/d8 --lib "$JAR" --min-api 22 --desugared-lib build/desugar.json --output build $(find build/classes -name '*.class') $(ls libs/*.jar)
mkdir -p build/l8
java -cp "$BT/lib/d8.jar" com.android.tools.r8.L8 --lib "$JAR" --min-api 22 --desugared-lib build/desugar.json --output build/l8 $DS/desugar_jdk_libs-2.1.5.jar $DS/desugar_jdk_libs_configuration-2.1.5.jar
i=$(ls build/classes*.dex | wc -l)
for d in build/l8/classes*.dex; do i=$((i + 1)); mv "$d" build/classes$i.dex; done
mkdir -p build/lib && cp -R jni/* build/lib/

pack() { # $1 = tv | android, $2 = manifest, $3 = output name
  mkdir -p build/flavor-$1 && echo $1 > build/flavor-$1/flavor
  $BT/aapt2 link -o build/$1.apk -I "$JAR" --manifest "$2" build/res.zip -A assets -A build/flavor-$1 \
    --min-sdk-version 22 --target-sdk-version 34 $VERSION
  (cd build && zip -q $1.apk classes*.dex && zip -qr $1.apk lib)
  $BT/zipalign -f -p 4 build/$1.apk build/$1-aligned.apk
  $BT/apksigner sign --ks release.jks --ks-pass file:release.pass --v4-signing-enabled false --out "$3" build/$1-aligned.apk
  echo "built $(pwd)/$3"
}
# The phone build has no TV launcher entry and no TV banner
sed -e '/LEANBACK_LAUNCHER/d' -e 's| android:banner="@drawable/banner"||' AndroidManifest.xml > build/AndroidManifest-android.xml
# The version is in the file name, so you can tell builds apart in Telegram, Downloads and on the TV
if [ -n "$TEST_EXPORT" ]; then # emulator testing: WebActivity + IptvActivity exported so `adb shell am start` can open a test page, and Home answers the HOME key (the emulator has no other launcher)
  sed -e 's|\(\.WebActivity" android:exported="\)false|\1true|' -e 's|<application |<application android:debuggable="true" |' -e 's|\(\.IptvActivity" android:exported="\)false|\1true|' -e 's|\(\.TitleActivity" android:exported="\)false|\1true|' -e 's|\(\.PlayerActivity" android:exported="\)false|\1true|' -e 's|\(\.DownloadsActivity" android:exported="\)false|\1true|' -e 's|\(\.AuthActivity" android:exported="\)false|\1true|' -e 's|\(\.Cast\$Keep" android:exported="\)false|\1true|' -e 's|<category android:name="android.intent.category.LEANBACK_LAUNCHER"/>|&<category android:name="android.intent.category.HOME"/><category android:name="android.intent.category.DEFAULT"/>|' AndroidManifest.xml > build/AndroidManifest-test.xml
  pack tv build/AndroidManifest-test.xml AnantPlay-TV-test.apk
  sed -e '/LEANBACK_LAUNCHER/d' -e 's| android:banner="@drawable/banner"||' build/AndroidManifest-test.xml > build/AndroidManifest-android-test.xml
  pack android build/AndroidManifest-android-test.xml AnantPlay-Android-test.apk
  exit 0
fi
if [ -n "$DEBUG_TV" ]; then # a real device: the normal TV build with web inspection on (chrome://inspect), nothing else changed
  sed -e 's|<application |<application android:debuggable="true" |' AndroidManifest.xml > build/AndroidManifest-debug.xml
  pack tv build/AndroidManifest-debug.xml AnantPlay-TV-debug.apk
  sed -e '/LEANBACK_LAUNCHER/d' -e 's| android:banner="@drawable/banner"||' build/AndroidManifest-debug.xml > build/AndroidManifest-android-debug.xml
  pack android build/AndroidManifest-android-debug.xml AnantPlay-Android-debug.apk   # the same for a real phone
  exit 0
fi
rm -f AnantPlay*.apk
pack tv AndroidManifest.xml AnantPlay-TV-v$VERSION_NAME.apk
pack android build/AndroidManifest-android.xml AnantPlay-Android-v$VERSION_NAME.apk
