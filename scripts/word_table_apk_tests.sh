#!/usr/bin/env bash

# Re-enter under a finite watchdog; nested drivers share the remaining budget.
MIANCAK_ENTRY="$(cd -- "$(dirname -- "$0")" && pwd)/$(basename -- "$0")"
if [ "${MIANCAK_TIMEOUT_SCRIPT:-}" != "$MIANCAK_ENTRY" ]; then
  exec python3 "$(dirname -- "$MIANCAK_ENTRY")/../scripts/run_with_timeout.py" --script "$MIANCAK_ENTRY" -- "$@"
fi
source "$(dirname -- "$MIANCAK_ENTRY")/adb_timeout.sh"
set -euo pipefail
verify_test_target word-table
mkdir -p test-results word-test-data
collect() {
  stop_progress
  timeout --foreground 15s adb logcat -b all -d > test-results/logcat.txt || true
  timeout --foreground 10s adb shell cat /proc/meminfo > test-results/guest-memory.txt || true
  timeout --foreground 15s adb pull /sdcard/Android/data/org.miancak.keyboard.debug/files/test-results test-results/device || true
  collect_verified_private_ui_evidence word-table
  python3 - <<'PY'
from pathlib import Path
for name in ('word-legacy-choice.png', 'word-tables-prepare-ready.png'):
    path = Path('test-results/device') / name
    if path.is_file():
        print('Screenshot artifact: ' + name + ' (' + str(path.stat().st_size) + ' bytes)')
PY
}
trap collect EXIT
start_progress
actual_api="$(adb shell getprop ro.build.version.sdk | tr -d '\r')"
if [[ -n "${MIANCAK_TEST_API:-}" && "$actual_api" != "$MIANCAK_TEST_API" ]]; then
  echo "Unexpected guest API: $actual_api"
  exit 1
fi
adb shell getprop > test-results/device-properties.txt
sha256sum artifacts/app-debug.apk artifacts/app-debug-androidTest.apk artifacts/word-baseline.apk > test-results/actual-apk-sha256.txt
python3 - <<'PY'
from pathlib import Path
import zipfile
with zipfile.ZipFile('artifacts/app-debug-androidTest.apk') as apk:
    # Keep the existing comparison table pinned when the production pack changes.
    Path('word-test-data/pinyin_simp.dict.yaml').write_bytes(apk.read('assets/quality/baseline.dict.yaml'))
    for name in ['8105.dict.yaml','others.dict.yaml','miancak_addon.dict.yaml']:
        Path('word-test-data',name).write_bytes(apk.read('assets/word-tables/'+name))
PY
adb install --no-incremental artifacts/word-baseline.apk
adb install --no-incremental artifacts/app-debug-androidTest.apk
adb shell svc wifi disable
adb shell svc data disable
adb shell settings put secure show_ime_with_hard_keyboard 1
if [[ "$actual_api" -ge 35 ]]; then
  adb shell settings put system font_scale 1.3
  adb shell cmd locale set-app-locales org.miancak.keyboard.debug --locales zh-CN
fi
adb shell mkdir -p /sdcard/Download
for file in word-test-data/*.dict.yaml; do adb push "$file" /sdcard/Download/; done
stage_wanxiang_test_assets artifacts/word-baseline.apk
install_wanxiang_test_assets
run_test() {
  local name="$1"
  shift
  echo "MIANCAK stage=$name; instrumentation limit=${MIANCAK_INSTRUMENT_TIMEOUT_SECONDS:-900}s"
  adb shell am instrument -w "$@" org.miancak.keyboard.debug.test/androidx.test.runner.AndroidJUnitRunner | tee "test-results/$name.log"
  if grep -Eq 'FAILURES|INSTRUMENTATION_FAILED|Process crashed|shortMsg=' "test-results/$name.log"; then exit 1; fi
  grep -Eq 'OK \(' "test-results/$name.log"
}
record_learning() {
  [[ "${MIANCAK_VERIFIED_TEST_SERIAL:-}" == "${ANDROID_SERIAL:-}" && -n "${ANDROID_SERIAL:-}" ]] || return 1
  python3 "$(dirname -- "$MIANCAK_ENTRY")/checked_word_learning.py" "$ANDROID_SERIAL" "$1"
}
run_test word-native -e class juloo.keyboard2.input.WordTableNativeTest,juloo.keyboard2.input.RimeConfigNativeTest
adb shell ime enable org.miancak.keyboard.debug/juloo.keyboard2.Keyboard2
run_test word-prepare -e class juloo.keyboard2.WordTableUiTest -e wordPhase prepare
adb shell am force-stop org.miancak.keyboard.debug
record_learning before-install
adb install --no-incremental -r artifacts/app-debug.apk
record_learning after-install
cmp test-results/learning-before-install.json test-results/learning-after-install.json
run_test word-verify -e class juloo.keyboard2.WordTableUiTest -e wordPhase verify
adb shell am force-stop org.miancak.keyboard.debug
record_learning before-reboot
reboot_verified_test_target
adb shell input keyevent KEYCODE_WAKEUP
if adb shell wm help 2>&1 | grep -q dismiss-keyguard; then adb shell wm dismiss-keyguard; else adb shell input keyevent 82; fi
record_learning after-reboot
cmp test-results/learning-before-reboot.json test-results/learning-after-reboot.json
run_test word-reboot -e class juloo.keyboard2.WordTableUiTest -e wordPhase reboot
