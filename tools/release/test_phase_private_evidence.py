import subprocess
import time
import unittest
from unittest.mock import patch

import device_smoke as driver

class PhaseEvidenceTests(unittest.TestCase):
    def test_allowlisted_markers_and_pid_are_correlated_to_phase_start(self):
        rows = """100.001 5 8 I MiancakReleaseTest: launcher-ready
102.002 6 8 I MiancakReleaseTest: offline-chinese-committed
102.003 7 9 I OtherTag: offline-english-committed
103.123 7 9 I MiancakReleaseTest: arbitrary-text
"""
        self.assertEqual(driver.phase_markers(rows, 101), [
            {"epoch": "102.002", "pid": 6, "stage": "offline-chinese-committed"}])

    def test_exit_filter_discards_neighbor_process_and_outside_time(self):
        package = driver.PACKAGE + ".debug"
        rows = "\n".join(f"timestamp=2026-12-02 01:22:{sec}.123 pid={pid} process={p} reason=6 (ANR)"
            for sec, pid, p in [("00", 1, package), ("15", 2, package+".test"), ("20", 3, package), ("55", 4, package)])
        result = driver.recent_exits(rows, package, "2026-12-02 01:22:10.000", "2026-12-02 01:22:35.999")
        self.assertEqual(result, [{"timestamp":"2026-12-02 01:22:20.123", "pid":3, "reason_code":6}])

    def test_private_cache_checks_names_status_type_and_size(self):
        with patch.object(driver.subprocess,"run") as run:
            for name in ("../prepare-final.png", "prepare-window.txt", "unknown-final.xml"):
                with self.assertRaises(ValueError):
                    driver.read_release_cache("emulator-5554", name, time.monotonic()+1)
            run.assert_not_called()
            png = bytes.fromhex("89504e470d0a1a0a") + b"test"
            for payload, code, error, expected in (
                (png, 0, b"", png), (png, 1, b"", None), (png, 0, b"denied", None),
                (b"error", 0, b"", None), (png + b"X"*driver.CACHE_LIMIT, 0, b"", None)):
                def fake(args, stdout, stderr, timeout):
                    self.assertEqual(args[:5], ["adb","-s","emulator-5554","shell","-T"])
                    self.assertIn("run-as org.miancak.keyboard.debug", args[5])
                    stdout.write(payload); stderr.write(error)
                    return subprocess.CompletedProcess(args, code)
                run.side_effect = fake
                self.assertEqual(driver.read_release_cache("emulator-5554", "prepare-final.png", time.monotonic()+1), expected)

    def test_optional_failure_does_not_mask_instrumentation_timeout(self):
        original = subprocess.TimeoutExpired("instrumentation", 600)
        with patch.object(driver, "shell", side_effect=["", "", "1700000000|2026-12-02 01:22:10", original]), \
                patch.object(driver, "collect_phase_details", side_effect=OSError("cache unavailable")) as collect:
            with self.assertRaises(subprocess.TimeoutExpired) as ctx:
                driver.phase("prepare")
            self.assertIs(ctx.exception, original)
            collect.assert_called_once_with("prepare", "1700000000|2026-12-02 01:22:10", True)


if __name__ == "__main__":
    from pathlib import Path
    import sys
    sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "scripts"))
    from run_with_timeout import guard_script
    guard_script(__file__)
    unittest.main()
