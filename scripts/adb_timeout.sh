# Sourced by APK drivers after their whole-script watchdog has started.
# Per-command bounds also cover commands used in collectors and pipelines.
MIANCAK_ADB_HELPER_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
MIANCAK_PROGRESS_PID=""
start_progress() {
  if [[ "${MIANCAK_PROGRESS:-1}" == 0 ]]; then return; fi
  # Separate watchdog shares the outer deadline; cancellation reaches logcat.
  python3 "$MIANCAK_ADB_HELPER_DIR/run_with_timeout.py" -- adb logcat -v brief \
    'MIANCAK-Acceptance:I' 'MIANCAK-Focus:I' 'MIANCAK-WordTables:I' '*:S' >> test-results/live-progress-local.log 2>&1 &
  MIANCAK_PROGRESS_PID=$!
}
stop_progress() {
  if [[ -n "$MIANCAK_PROGRESS_PID" ]]; then
    if jobs -pr | grep -Fxq "$MIANCAK_PROGRESS_PID"; then
      kill -TERM "$MIANCAK_PROGRESS_PID" 2>/dev/null || true
    fi
    wait "$MIANCAK_PROGRESS_PID" 2>/dev/null || true
    MIANCAK_PROGRESS_PID=""
  fi
}
adb() {
  local seconds="${MIANCAK_ADB_TIMEOUT_SECONDS:-30}"
  case "${1:-}" in
    install|install-multiple) seconds="${MIANCAK_ADB_INSTALL_TIMEOUT_SECONDS:-180}" ;;
    push|pull) seconds="${MIANCAK_ADB_TRANSFER_TIMEOUT_SECONDS:-120}" ;;
    wait-for-device) seconds="${MIANCAK_ADB_BOOT_TIMEOUT_SECONDS:-120}" ;;
    shell)
      if [[ "${2:-}" == am && "${3:-}" == instrument ]]; then
        seconds="${MIANCAK_INSTRUMENT_TIMEOUT_SECONDS:-900}"
      fi ;;
  esac
  command timeout --foreground --signal=TERM --kill-after=5s "${seconds}s" adb "$@"
}

# Refuse unrelated/pre-existing app installs before collectors or mutation.
# CI independently creates the fresh wiped AVD; this never clears user data.
verify_test_target() {
  local serial
  serial="$(python3 "$MIANCAK_ADB_HELPER_DIR/public_test_evidence.py" target --scenario "$1")" || return
  export ANDROID_SERIAL="$serial"
  MIANCAK_VERIFIED_TEST_SERIAL="$serial"
}

# Public resource inputs only. Keep them out of APK/test evidence artifacts.
# Call after verify_test_target and before any app setup uses the files.
stage_wanxiang_test_assets() {
  test -n "${MIANCAK_VERIFIED_TEST_SERIAL:-}" && test "$MIANCAK_VERIFIED_TEST_SERIAL" = "$ANDROID_SERIAL" || return 1
  local fixture_dir="${MIANCAK_WANXIANG_FIXTURE_DIR:-.native/wanxiang-downloads}" mode
  local setup="${2:-files}"
  local flags=()
  if [[ "$setup" == https ]]; then flags+=(--base-only); fi
  mode="$(python3 "$MIANCAK_ADB_HELPER_DIR/wanxiang_test_assets.py" "$1" --directory "$fixture_dir" "${flags[@]}")" || return 1
  MIANCAK_TEST_SPLIT_RESOURCES="$mode"
  if [[ "$mode" == split ]]; then
    adb shell mkdir -p /sdcard/Download
    adb push "$fixture_dir/base-v18.1.13.zip" /sdcard/Download/miancak-fixture-base.zip
    if [[ "$setup" == files ]]; then
      adb push "$fixture_dir/wanxiang-lts-zh-hans.gram" /sdcard/Download/miancak-fixture-grammar.gram
    fi
    adb shell 'printf "invalid fixture\n" > /sdcard/Download/miancak-fixture-corrupt.gram'
  fi
}

install_wanxiang_test_assets() {
  if [[ "${MIANCAK_TEST_SPLIT_RESOURCES:-}" != split ]]; then return; fi
  adb shell am instrument -w -e class juloo.keyboard2.WanxiangSetupTest \
    org.miancak.keyboard.debug.test/androidx.test.runner.AndroidJUnitRunner | tee test-results/wanxiang-setup.log
  if grep -Eq 'FAILURES|INSTRUMENTATION_FAILED|Process crashed|shortMsg=' test-results/wanxiang-setup.log; then return 1; fi
  grep -Eq 'OK \(' test-results/wanxiang-setup.log
}

# Prove a changed kernel boot plus a ready Android framework on the same
# previously verified disposable serial. ADB reconnect alone is not proof.
reboot_verified_test_target() {
  local serial="${MIANCAK_VERIFIED_TEST_SERIAL:-}" before after confirm ready
  local uuid='^[[:xdigit:]]{8}-[[:xdigit:]]{4}-[[:xdigit:]]{4}-[[:xdigit:]]{4}-[[:xdigit:]]{12}$'
  [[ "$serial" =~ ^emulator-[0-9]+$ && "$serial" == "${ANDROID_SERIAL:-}" ]] || return 1
  before="$(timeout --foreground 5s adb -s "$serial" shell cat /proc/sys/kernel/random/boot_id | tr -d '\r')" || return
  [[ "$before" =~ $uuid && "$before" != 00000000-0000-0000-0000-000000000000 ]] || return 1
  timeout --foreground 30s adb -s "$serial" reboot || return
  timeout --foreground 90s adb -s "$serial" wait-for-device || return
  local until=$((SECONDS + 150))
  while (( SECONDS < until )); do
    if after="$(timeout --foreground 5s adb -s "$serial" shell cat /proc/sys/kernel/random/boot_id | tr -d '\r')" &&
        [[ "$after" =~ $uuid && "$after" != 00000000-0000-0000-0000-000000000000 && "${after,,}" != "${before,,}" ]] &&
        ready="$(timeout --foreground 5s adb -s "$serial" shell getprop sys.boot_completed | tr -d '\r')" &&
        [[ "$ready" == 1 ]] &&
        confirm="$(timeout --foreground 5s adb -s "$serial" shell cat /proc/sys/kernel/random/boot_id | tr -d '\r')" &&
        [[ "$confirm" == "$after" ]]; then
      printf '%s\n' 'Verified disposable guest rebooted and Android is ready.'
      return 0
    fi
    sleep 1
  done
  printf '%s\n' 'Disposable guest did not prove a changed boot and Android readiness.' >&2
  return 1
}

collect_verified_private_ui_evidence() {
  [[ -n "${MIANCAK_VERIFIED_TEST_SERIAL:-}" && "${MIANCAK_VERIFIED_TEST_SERIAL}" == "${ANDROID_SERIAL:-}" ]] || return 0
  timeout --foreground 17s python3 "$MIANCAK_ADB_HELPER_DIR/collect_private_ui_evidence.py" "$1" "$ANDROID_SERIAL" || true
}
