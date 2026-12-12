#!/bin/bash
# Provision a headless API-33 x86_64 emulator on the GitHub runner (KVM) using the
# android-tv system image: its UI_MODE_TYPE_TELEVISION is what App.tv keys on, so the TV
# flavor's cast receiver (port 8765) starts and /play drives PlayerActivity — the APK
# under test is untouched. Probes the rotation lock the acceptance tests need.
set -euo pipefail
OUT="${OUT:-out}"; mkdir -p "$OUT"
echo "breadcrumb: start OUT=$OUT ANDROID_HOME=${ANDROID_HOME:-<unset>} pwd=$(pwd)" | tee "$OUT/provision_breadcrumb.txt"
command -v adb >/dev/null || export PATH="$ANDROID_HOME/platform-tools:$PATH"

echo "== KVM =="
if [ ! -e /dev/kvm ]; then
  echo 'KERNEL=="kvm", GROUP="kvm", MODE="0666", OPTIONS+="static_node=kvm"' | sudo tee /etc/udev/rules.d/99-kvm4all.rules
  sudo udevadm control --reload-rules
  sudo udevadm trigger --name-match=kvm
fi
ls -l /dev/kvm | tee "$OUT/kvm.txt"
if [ ! -w /dev/kvm ]; then
  sudo chmod 666 /dev/kvm || true
fi
ls -l /dev/kvm | tee -a "$OUT/kvm.txt"
[ -w /dev/kvm ] || { echo "FAIL: /dev/kvm not writable"; exit 2; }

echo "== SDK packages =="
SDKMANAGER="${ANDROID_HOME}/cmdline-tools/latest/bin/sdkmanager"
if [ ! -x "$SDKMANAGER" ]; then
  SDKMANAGER=$(find "${ANDROID_HOME:-/nonexistent}" -name sdkmanager -type f 2>/dev/null | head -1 || true)
fi
if [ -z "${SDKMANAGER:-}" ] || [ ! -x "$SDKMANAGER" ]; then
  SDKMANAGER=$(command -v sdkmanager || true)
fi
echo "sdkmanager=$SDKMANAGER" | tee -a "$OUT/provision_breadcrumb.txt"
[ -n "$SDKMANAGER" ] || { echo "FAIL: sdkmanager not found"; exit 3; }
yes | timeout 120 "$SDKMANAGER" --licenses > /dev/null || true
# Discover the android-tv image id from the repo itself (API 33 preferred, else the newest)
timeout 180 "$SDKMANAGER" --list_installed > "$OUT/sdk_installed.txt" 2>/dev/null || true
timeout 300 "$SDKMANAGER" --list 2>/dev/null | grep -oE "system-images;android-[0-9]+;android-tv;x86_64" | sort -uV > "$OUT/tv_images.txt" || true
cat "$OUT/tv_images.txt" | tee -a "$OUT/provision_breadcrumb.txt"
IMG=$(grep "android-33" "$OUT/tv_images.txt" | head -1 || true)
[ -n "$IMG" ] || IMG=$(tail -1 "$OUT/tv_images.txt" || true)
if [ -z "$IMG" ]; then
  echo "FAIL: no android-tv x86_64 system image in the repository"
  exit 3
fi
echo "using image $IMG" | tee -a "$OUT/provision_breadcrumb.txt"
echo "export CI_SYSTEM_IMAGE=$IMG" >> "$OUT/provision_env.sh"
timeout 600 "$SDKMANAGER" "platform-tools" "emulator" "$IMG" > "$OUT/sdkmanager.log" 2>&1 \
  || { echo "FAIL: sdkmanager install failed/timed out"; tail -20 "$OUT/sdkmanager.log"; exit 3; }
tail -3 "$OUT/sdkmanager.log"
echo "sdk packages done $(date -u +%T)" | tee -a "$OUT/provision_breadcrumb.txt"

echo "== AVD =="
AVDMANAGER=$(dirname "$SDKMANAGER")/avdmanager
[ -x "$AVDMANAGER" ] || AVDMANAGER=$(command -v avdmanager || true)
[ -n "$AVDMANAGER" ] || { echo "FAIL: avdmanager not found"; exit 3; }
printf 'no\nno\n' | "$AVDMANAGER" create avd -n ci -k "$IMG" -d tv_720p --force \
  > "$OUT/avdmanager.log" 2>&1 || { echo "FAIL: avdmanager create failed"; cat "$OUT/avdmanager.log"; exit 3; }
cat "$OUT/avdmanager.log"
"$AVDMANAGER" list avd > "$OUT/avd_list.txt" 2>&1 || true
cat "$OUT/avd_list.txt"
if ! grep -q "Name: ci" "$OUT/avd_list.txt"; then
  echo "FAIL: AVD ci missing from avdmanager list"
  exit 3
fi
# avdmanager may place the AVD under the XDG config dir; the emulator only searches
# ANDROID_AVD_HOME / SDK_HOME/avd / HOME/.android — pin it to wherever it really is.
AVD_PATH=$(awk '/Name: ci/{f=1} f && /Path:/{print $2; exit}' "$OUT/avd_list.txt")
export ANDROID_AVD_HOME=$(dirname "$AVD_PATH")
echo "AVD ci created at $AVD_PATH (ANDROID_AVD_HOME=$ANDROID_AVD_HOME)" | tee -a "$OUT/provision_breadcrumb.txt"
echo "export ANDROID_AVD_HOME=$ANDROID_AVD_HOME" >> "$OUT/provision_env.sh"

echo "== boot =="
# The android-tv image has ro.adb.secure=1: the emulator pre-authorizes the host key that
# exists when it starts, so generate it BEFORE booting the guest or every adb call is
# "device unauthorized".
adb start-server
ls -la "$HOME/.android/adbkey" "$HOME/.android/adbkey.pub" 2>&1 | tee -a "$OUT/provision_breadcrumb.txt"
# ANDROID_AVD_HOME was exported above (XDG vs legacy path mismatch)
echo "booting with ANDROID_AVD_HOME=${ANDROID_AVD_HOME:-<default>}" | tee -a "$OUT/provision_breadcrumb.txt"
EMULATOR="${ANDROID_HOME}/emulator/emulator"
nohup "$EMULATOR" -avd ci -no-window -no-audio -no-boot-anim -no-snapshot -gpu swiftshader_indirect \
  -camera-back none -camera-front none > "$OUT/emulator.log" 2>&1 &
echo $! > "$OUT/emulator.pid"
export PATH="${ANDROID_HOME}/platform-tools:$PATH"
sleep 3
if ! kill -0 "$(cat "$OUT/emulator.pid")" 2>/dev/null; then
  echo "FAIL: emulator process died immediately"; tail -30 "$OUT/emulator.log"; exit 4
fi
echo "emulator started, waiting for adb" | tee -a "$OUT/provision_breadcrumb.txt"
timeout 180 adb wait-for-device || { echo "FAIL: no adb device within 180s"; adb devices; tail -30 "$OUT/emulator.log"; exit 4; }
# wait-for-device succeeds on an unauthorized device too: require full authorization
STATE=""
for i in $(seq 1 45); do
  STATE=$(adb devices | awk '$1 ~ /^emulator/ {print $2; exit}')
  [ "$STATE" = "device" ] && break
  sleep 2
done
echo "adb state after boot: '$STATE'" | tee -a "$OUT/provision_breadcrumb.txt"
if [ "$STATE" != "device" ]; then
  adb kill-server; adb start-server; sleep 5
  for i in $(seq 1 30); do
    STATE=$(adb devices | awk '$1 ~ /^emulator/ {print $2; exit}')
    [ "$STATE" = "device" ] && break
    sleep 2
  done
  echo "adb state after server restart: '$STATE'" | tee -a "$OUT/provision_breadcrumb.txt"
fi
if [ "$STATE" != "device" ]; then
  echo "FAIL: adb state is '$STATE' (not device)"; adb devices; exit 4
fi
for i in $(seq 1 180); do
  b=$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r' || true)
  [ "$b" = "1" ] && break
  sleep 2
done
echo "boot_completed check: '$b' after ~$((i*2))s" | tee -a "$OUT/provision_breadcrumb.txt"
[ "$(adb shell getprop sys.boot_completed | tr -d '\r')" = "1" ] || { echo "FAIL: boot"; tail -30 "$OUT/emulator.log"; exit 3; }
echo "booted in ~$((i*2))s"
adb shell settings put global window_animation_scale 0
adb shell settings put global transition_animation_scale 0
adb shell settings put global animator_duration_scale 0

# The android-tv image reports UI_MODE_TYPE_TELEVISION, which is what App.tv keys on
# (Build.DEVICE stays emu64x — every prop route was probed and blocked on this image:
#  setprop refused, -prop loses to build.prop, disable-verity cannot write vbmeta).
echo "== TV mode evidence + rotation probe =="
adb shell dumpsys display 2>/dev/null | grep -iE "mUiMode|uiMode|orientation" | head -5 | tee -a "$OUT/provision_breadcrumb.txt" || true
adb shell settings put system accelerometer_rotation 0
adb shell settings put system user_rotation 1
sleep 3
adb shell dumpsys window displays 2>/dev/null | grep -iE "rotation|mDisplayRotation|init=" | head -6 | tee "$OUT/rotation_probe.txt" || true
adb shell settings put system user_rotation 0
sleep 2
echo "rotation probe written" | tee -a "$OUT/provision_breadcrumb.txt"

echo "== permissions + port forward (runner -> app cast server on the device) =="
adb shell pm grant me.champdev.weblock android.permission.POST_NOTIFICATIONS 2>/dev/null || true
# FORWARD (runner:8765 -> device:8765): the test curls the app's own Cast HTTP server.
# The previous REVERSE redirected device-local 8765 to a runner port nothing listens on,
# so every /play and /status request went nowhere.
adb forward tcp:8765 tcp:8765
adb forward --list
echo "PROVISION OK"
