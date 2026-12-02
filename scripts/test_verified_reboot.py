import os
from pathlib import Path
import subprocess
import tempfile
import unittest

class VerifiedRebootTest(unittest.TestCase):
    def fake(self, mode):
        helper = Path(__file__).with_name("adb_timeout.sh").resolve()
        with tempfile.TemporaryDirectory() as temp:
            env = {**os.environ, "MODE": mode, "FAKE_STATE": temp+"/reboot"}
            result = subprocess.run(["bash", "-c", r'''
set -euo pipefail
source "$1"
export ANDROID_SERIAL=emulator-5554
MIANCAK_VERIFIED_TEST_SERIAL=emulator-5554
if [[ $MODE == wrong-serial ]]; then ANDROID_SERIAL=emulator-5556; fi
timeout() {
  shift 2
  [[ "$1 $2 $3" == "adb -s emulator-5554" ]] || return 88
  shift 3
  case "$*" in
    reboot) touch "$FAKE_STATE" ;;
    wait-for-device) ;;
    "shell cat /proc/sys/kernel/random/boot_id")
      if [[ ! -e $FAKE_STATE || $MODE == stale ]]; then echo 11111111-ffff-EEEE-0000-111111111111
      elif [[ $MODE == malformed ]]; then echo 'Permission denied'
      else echo 22222222-aaaa-bbbb-cccc-333333333333; fi ;;
    "shell getprop sys.boot_completed")
      if [[ $MODE == new-not-ready ]]; then echo 0; else echo 1; fi ;;
    *) return 89 ;;
  esac
}
sleep() { SECONDS=$((SECONDS + 151)); }
reboot_verified_test_target
''', "fake", str(helper)], env=env, capture_output=True, text=True, timeout=5)
            return result, Path(env["FAKE_STATE"]).exists()

    def test_ready_with_changed_id(self):
        result, rebooted = self.fake("ready")
        self.assertTrue(rebooted)
        self.assertEqual(result.returncode, 0, result.stderr)

    def test_stale_bad_or_unready_rejected(self):
        for case in ("stale", "malformed", "new-not-ready"):
            with self.subTest(case=case):
                result, rebooted = self.fake(case)
                self.assertTrue(rebooted)
                self.assertNotEqual(result.returncode, 0)
                self.assertNotIn("Verified", result.stdout)

    def test_wrong_target_is_not_rebooted(self):
        result, rebooted = self.fake("wrong-serial")
        self.assertFalse(rebooted)
        self.assertNotEqual(result.returncode, 0)


if __name__ == "__main__":
    from run_with_timeout import guard_script
    guard_script(__file__)
    unittest.main()
