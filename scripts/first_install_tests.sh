#!/usr/bin/env bash

# Re-enter under a finite watchdog; nested drivers share the remaining budget.
MIANCAK_ENTRY="$(cd -- "$(dirname -- "$0")" && pwd)/$(basename -- "$0")"
if [ "${MIANCAK_TIMEOUT_SCRIPT:-}" != "$MIANCAK_ENTRY" ]; then
  exec python3 "$(dirname -- "$MIANCAK_ENTRY")/../scripts/run_with_timeout.py" --script "$MIANCAK_ENTRY" -- "$@"
fi
source "$(dirname -- "$MIANCAK_ENTRY")/adb_timeout.sh"
set -euo pipefail
verify_test_target first-install
if adb shell pm list packages | tr -d '\r' | grep -qx 'package:org.miancak.keyboard.debug'; then
  echo 'Fresh-install guest already contains MIANCAK; refuse a prepared-state test.'
  exit 1
fi
actual_api="$(adb shell getprop ro.build.version.sdk | tr -d '\r')"
test "$actual_api" = "$MIANCAK_TEST_API"
mkdir -p test-results
collect() {
  local driver_exit=$?
  if [[ "$driver_exit" -ne 0 ]]; then
    # Save the actual foreground before other diagnostics or guest teardown.
    (umask 077; timeout --foreground 15s adb exec-out screencap -p > test-results/foreground-on-failure.png) || true
  fi
  stop_progress
  timeout --foreground 15s adb logcat -d > test-results/logcat.txt || true
  timeout --foreground 15s adb shell dumpsys meminfo org.miancak.keyboard.debug > test-results/app-memory.txt || true
  timeout --foreground 15s adb shell dumpsys window windows > test-results/windows.txt || true
  timeout --foreground 15s adb shell dumpsys input_method > test-results/input-method.txt || true
  timeout --foreground 15s adb pull /sdcard/Android/data/org.miancak.keyboard.debug/files/test-results test-results/device || true
  collect_verified_private_ui_evidence first-install
}
trap collect EXIT
start_progress
sha256sum artifacts/app-debug.apk > test-results/apk-sha256.txt
adb shell getprop > test-results/device-properties.txt
adb install artifacts/app-debug.apk
adb install artifacts/app-debug-androidTest.apk
if [[ "$actual_api" -ge 33 && "$MIANCAK_ENTRY_ORDER" == settings-first ]]; then
  adb shell cmd locale set-app-locales org.miancak.keyboard.debug --locales zh-CN
  adb shell cmd locale get-app-locales org.miancak.keyboard.debug > test-results/app-locale.txt
  grep -qi 'zh' test-results/app-locale.txt
fi
adb shell svc wifi disable
adb shell svc data disable
setup_mode="${MIANCAK_WANXIANG_SETUP_MODE:-files}"
case "$setup_mode" in
  files|https) stage_wanxiang_test_assets artifacts/app-debug.apk "$setup_mode" ;;
  https-one-click) ;; # Fresh launcher; no local fixture or mirror.
  *) echo 'Unexpected Wanxiang setup mode' >&2; exit 1 ;;
esac
run_phase() {
  local phase="$1"
  shift
  local default_timeout=900
  # The APK allows 15 minutes of transfer; leave time for native activation and editor checks.
  if [[ "$phase" == clean-install && "$setup_mode" == https* ]]; then default_timeout=1500; fi
  timeout --foreground "${MIANCAK_INSTRUMENT_TIMEOUT_SECONDS:-$default_timeout}s" adb shell am instrument -w -e class juloo.keyboard2.FirstInstallTest \
    -e entryOrder "$MIANCAK_ENTRY_ORDER" -e evidencePhase "$phase" "$@" \
    org.miancak.keyboard.debug.test/androidx.test.runner.AndroidJUnitRunner | tee "test-results/$phase.log"
  if grep -Eq 'FAILURES|INSTRUMENTATION_FAILED|Process crashed|shortMsg=' "test-results/$phase.log"; then exit 1; fi
  grep -Eq 'OK \(' "test-results/$phase.log"
}
run_phase clean-install -e setupMode "$setup_mode"
adb shell am force-stop org.miancak.keyboard.debug
run_phase reopen -e revisit true
# Revisit the same normally configured install after a real guest reboot.
# Require a new kernel ID and completed Android boot, not just ADB reconnect.
before_boot="$(adb shell cat /proc/sys/kernel/random/boot_id | tr -d '\r')"
[[ "$before_boot" =~ ^[a-f0-9-]{36}$ ]]
printf '%s\n' "$before_boot" > test-results/first-install-boot-id-before.txt
adb reboot
boot_deadline=$((SECONDS + 180))
boot_complete=false
while (( SECONDS < boot_deadline )); do
  after_boot=""; completed=""
  if after_boot="$(timeout --foreground 5s adb shell cat /proc/sys/kernel/random/boot_id 2>>test-results/first-install-reboot-adb-errors.txt | tr -d '\r')"; then
    printf '%s\n' "$after_boot" > test-results/first-install-boot-id-after.txt
  fi
  if completed="$(timeout --foreground 5s adb shell getprop sys.boot_completed 2>>test-results/first-install-reboot-adb-errors.txt | tr -d '\r')"; then
    printf '%s\n' "$completed" > test-results/first-install-boot-completed.txt
  fi
  printf 'elapsed=%s bootId=%s bootCompleted=%s\n' "$((180 + SECONDS - boot_deadline))" "$after_boot" "$completed" \
    >> test-results/first-install-reboot-observations.txt
  if [[ "$after_boot" =~ ^[a-f0-9-]{36}$ && "$after_boot" != "$before_boot" && "$completed" == 1 ]]; then
    boot_complete=true
    break
  fi
  sleep 1
done
if [[ "$boot_complete" != true ]]; then
  echo 'Fresh-install guest did not complete a real reboot within 180 seconds.' >&2
  exit 1
fi
adb shell input keyevent KEYCODE_WAKEUP
if adb shell wm help 2>&1 | grep -q dismiss-keyguard; then
  adb shell wm dismiss-keyguard
else
  adb shell input keyevent 82
fi
adb shell svc wifi disable
adb shell svc data disable
run_phase reboot -e revisit true
