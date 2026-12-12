#!/bin/bash
# Provision a headless API-33 x86_64 emulator on the GitHub runner (KVM), then make the
# TV receiver (cast server) reachable: App.tv needs flavor=tv AND (TV mode | Build.DEVICE
# == "macapk"). A phone image has a touchscreen and normal uiMode, so we set
# ro.product.device=macapk the way the Mac runtime does — device-side test fixture only,
# the APK under test is untouched.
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
timeout 600 "$SDKMANAGER" "platform-tools" "emulator" "system-images;android-33;google_apis;x86_64" > "$OUT/sdkmanager.log" 2>&1 \
  || { echo "FAIL: sdkmanager install failed/timed out"; tail -20 "$OUT/sdkmanager.log"; exit 3; }
tail -3 "$OUT/sdkmanager.log"
echo "sdk packages done $(date -u +%T)" | tee -a "$OUT/provision_breadcrumb.txt"

echo "== AVD =="
AVDMANAGER=$(dirname "$SDKMANAGER")/avdmanager
[ -x "$AVDMANAGER" ] || AVDMANAGER=$(command -v avdmanager || true)
[ -n "$AVDMANAGER" ] || { echo "FAIL: avdmanager not found"; exit 3; }
printf 'no\nno\n' | "$AVDMANAGER" create avd -n ci -k "system-images;android-33;google_apis;x86_64" -d pixel_4 --force \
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

echo "== force ro.product.device=macapk (TV receiver on a phone image) =="
echo "adb identity: $(adb shell id 2>/dev/null | tr -d '\r')" | tee -a "$OUT/provision_breadcrumb.txt"
adb root > "$OUT/adb_root.txt" 2>&1 || true
cat "$OUT/adb_root.txt"
sleep 3
adb wait-for-device
for i in $(seq 1 30); do
  id_out=$(adb shell id 2>/dev/null | tr -d '\r')
  case "$id_out" in *uid=0*) break;; esac
  sleep 1
done
echo "after root: $id_out" | tee -a "$OUT/provision_breadcrumb.txt"

# Path 1: does this emulator accept -prop ro.product.device=...? (probe the help text)
"${ANDROID_HOME}/emulator/emulator" -help-all > "$OUT/emulator_help.txt" 2>&1 || true
grep -iE "^\s*-prop|property" "$OUT/emulator_help.txt" | head -10 || true
PROPFLAG=""
if grep -qE "^\s*-prop " "$OUT/emulator_help.txt"; then PROPFLAG="-prop ro.product.device=macapk"; fi
echo "propflag='$PROPFLAG'" | tee -a "$OUT/provision_breadcrumb.txt"

# Path 2: a direct setprop (works only if the property service allows rewriting this ro.*)
adb shell "setprop ro.product.device macapk" > "$OUT/setprop.txt" 2>&1 || true
cat "$OUT/setprop.txt"
DEV=$(adb shell getprop ro.product.device | tr -d '\r')
echo "after setprop: $DEV" | tee -a "$OUT/provision_breadcrumb.txt"

if [ "$DEV" != "macapk" ] && [ -n "$PROPFLAG" ]; then
  # Path 3: relaunch the emulator with -prop
  echo "relaunching emulator with $PROPFLAG" | tee -a "$OUT/provision_breadcrumb.txt"
  adb emu kill > /dev/null 2>&1 || true
  sleep 5
  pkill -f "emulator -avd ci" 2>/dev/null || true
  sleep 2
  nohup "${ANDROID_HOME}/emulator/emulator" -avd ci -no-window -no-audio -no-boot-anim -no-snapshot \
    -gpu swiftshader_indirect -camera-back none -camera-front none $PROPFLAG > "$OUT/emulator.log" 2>&1 &
  echo $! > "$OUT/emulator.pid"
  timeout 180 adb wait-for-device || { echo "FAIL: no adb after -prop relaunch"; exit 4; }
  for i in $(seq 1 120); do
    [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = "1" ] && break
    sleep 2
  done
  DEV=$(adb shell getprop ro.product.device | tr -d '\r')
  echo "after -prop relaunch: $DEV" | tee -a "$OUT/provision_breadcrumb.txt"
fi

if [ "$DEV" != "macapk" ]; then
  # Path 4: disable verity + remount + patch build.prop (classic route)
  adb disable-verity > "$OUT/disable_verity.txt" 2>&1 || true
  cat "$OUT/disable_verity.txt"
  if grep -qi "reboot" "$OUT/disable_verity.txt"; then
    adb reboot; adb wait-for-device
    for i in $(seq 1 90); do
      [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = "1" ] && break
      sleep 2
    done
    adb root > /dev/null 2>&1 || true; sleep 3; adb wait-for-device
  fi
  adb remount > "$OUT/remount.txt" 2>&1 || true
  cat "$OUT/remount.txt"
  force_prop() {
    local f="$1"
    adb remount > /dev/null 2>&1 || true
    if adb shell "grep -q '^ro.product.device=' '$f' 2>/dev/null"; then
      adb shell "sed -i 's/^ro\\.product\\.device=.*/ro.product.device=macapk/' '$f'" 2>&1 || true
    else
      adb shell "echo 'ro.product.device=macapk' >> '$f'" 2>&1 || true
    fi
    adb shell "grep '^ro.product.device=' '$f' 2>/dev/null || true"
  }
  force_prop /system/build.prop
  force_prop /product/build.prop
  adb reboot
  adb wait-for-device
  for i in $(seq 1 90); do
    [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = "1" ] && break
    sleep 2
  done
  DEV=$(adb shell getprop ro.product.device | tr -d '\r')
  echo "ro.product.device=$DEV" | tee -a "$OUT/provision_breadcrumb.txt"
fi

if [ "$DEV" != "macapk" ]; then
  echo "FAIL: could not set ro.product.device (got '$DEV') — cast receiver will not start" | tee -a "$OUT/provision_breadcrumb.txt"
  adb shell "grep -r '^ro.product.device=' /system/build.prop /product/build.prop /vendor/build.prop 2>/dev/null" || true
  exit 4
fi
echo "macapk confirmed" | tee -a "$OUT/provision_breadcrumb.txt"

echo "== permissions + port reverse (runner <-> app cast server) =="
adb shell pm grant me.champdev.weblock android.permission.POST_NOTIFICATIONS 2>/dev/null || true
adb reverse tcp:8765 tcp:8765
adb reverse --list
echo "PROVISION OK"
