import contextlib
import io
import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch
from zipfile import ZipFile

import device_smoke as smoke


class Code8Gates(unittest.TestCase):
    def test_rejects_old_or_wrong_instrumentation_phase_even_with_junit_ok(self):
        with tempfile.TemporaryDirectory() as directory, patch.object(smoke, "RESULTS", Path(directory)), \
                patch.object(smoke, "collect_phase_details"):
            for prefix, passing in (("", False),
                ("INSTRUMENTATION_STATUS: miancakSignedPhase=yaml-import\n", True),
                ("INSTRUMENTATION_STATUS: miancakSignedPhase=verify\n", False),
                ("INSTRUMENTATION_STATUS: miancakSignedPhase=yaml-import\n" * 2, False)):
                with self.subTest(prefix=prefix), contextlib.redirect_stdout(io.StringIO()), \
                        patch.object(smoke, "shell", side_effect=["", "", "", prefix + "\nOK (1 test)\n"]) as shell:
                    if passing:
                        smoke.phase("yaml-import", code8=True, custom_yaml=True)
                        self.assertIn("releaseYamlSha", shell.call_args.args)
                    else:
                        with self.assertRaisesRegex(smoke.ops.ReleaseError, "RELEASE_INPUT_YAML_IMPORT"):
                            smoke.phase("yaml-import", code8=True, custom_yaml=True)

    def test_signed_setup_stream_reassembles_chunks_and_reports_allowlisted_stages_only(self):
        def fake_capture(command, timeout, limit, *, on_chunk):
            self.assertEqual(command[:3], ["adb", "shell", "-T"])
            self.assertGreater(timeout, 1260)
            for chunk in (b"untrusted detail\nINSTRUMENTATION_STATUS: miancak_stage=signed",
                          b"-setup-tapped\r\nINSTRUMENTATION_STATUS: miancak_stage=signed-setup-tapped\n",
                          b"INSTRUMENTATION_STATUS: miancak_stage=signed-setup-transfer-70\n",
                          b"INSTRUMENTATION_STATUS: miancak_stage=signed-setup-transfer-93\n",
                          b"INSTRUMENTATION_STATUS: miancak_stage=signed-setup-transfer-999\n"):
                on_chunk(chunk)
            return "bounded", {"status": "captured", "returncode": 0}
        with patch.object(smoke, "diagnostic_capture", side_effect=fake_capture), \
                contextlib.redirect_stdout(io.StringIO()) as output:
            self.assertEqual(smoke.capture_signed_setup(["am", "instrument"])[2], {"tapped", "transfer-70", "transfer-93"})
            self.assertEqual(output.getvalue().splitlines(), [
                "RELEASE_SIGNED_WANXIANG tapped", "RELEASE_SIGNED_WANXIANG transfer-70", "RELEASE_SIGNED_WANXIANG transfer-93"])

    def test_signed_setup_cannot_pass_on_junit_ok_after_terminal_or_without_ready(self):
        complete = {"network", "tapped", "ready", "offline"}
        stdout = "INSTRUMENTATION_STATUS: miancakSignedPhase=public-setup\nOK (1 test)"
        state = {"status": "captured", "returncode": 0, "truncated": False}
        for stages, error in [(complete, None), (complete - {"ready"}, "RELEASE_INPUT_PUBLIC_SETUP"),
                              (complete | {"terminal-integrity"}, "RELEASE_SIGNED_WANXIANG_TERMINAL_INTEGRITY")]:
            with self.subTest(stages=stages), tempfile.TemporaryDirectory() as directory, \
                    patch.object(smoke, "RESULTS", Path(directory)), patch.object(smoke, "shell", return_value=""), \
                    patch.object(smoke, "collect_phase_details"), \
                    patch.object(smoke, "capture_signed_setup", return_value=(stdout, state, stages)), \
                    contextlib.redirect_stdout(io.StringIO()):
                if error:
                    with self.assertRaisesRegex(smoke.ops.ReleaseError, error):
                        smoke.phase("public-setup", code8=True, setup_resources=True, fresh_download=True)
                else:
                    smoke.phase("public-setup", code8=True, setup_resources=True, fresh_download=True)

    def test_stage_records_failure_without_persisting_untrusted_error_text(self):
        with tempfile.TemporaryDirectory() as directory, patch.object(smoke, "RESULTS", Path(directory)), \
                contextlib.redirect_stdout(io.StringIO()) as output:
            with self.assertRaisesRegex(ValueError, "hypothetical guest sensitive text"):
                with smoke.code8_stage("public-wanxiang-download", True, identity="c" * 64):
                    raise ValueError("hypothetical guest sensitive text")
            records = [json.loads(line) for line in (Path(directory) / "code8-phases.jsonl").read_text().splitlines()]
            self.assertEqual([r["status"] for r in records], ["started", "failed"])
            self.assertEqual(records[-1]["reason"], "ValueError")
            self.assertNotIn("hypothetical guest sensitive text", output.getvalue())

    def test_disposable_install_readback_checks_normal_android_path_and_exact_hash(self):
        path = b"/data/app/~~a+b-==/org.miancak.keyboard-abc=/base.apk"
        digest = "a" * 64
        package = subprocess.CompletedProcess([], 0, b"package:" + path + b"\n", b"")
        good = subprocess.CompletedProcess([], 0, digest.encode() + b"  " + path + b"\n", b"")
        wrong = subprocess.CompletedProcess([], 0, b"0" * 64 + b"  " + path + b"\n", b"")
        with patch.object(smoke, "snapshot_command", side_effect=[package, good]) as read:
            smoke.verified_installed_apk(digest)
            self.assertEqual(read.call_args.args, ("sha256sum", path.decode()))
        with patch.object(smoke, "snapshot_command", side_effect=[package, wrong]):
            with self.assertRaisesRegex(smoke.ops.ReleaseError, "RELEASE_CODE8_INSTALLED_APK_DIGEST"):
                smoke.verified_installed_apk(digest)
        multiple = subprocess.CompletedProcess([], 0, package.stdout * 2, b"")
        with patch.object(smoke, "snapshot_command", return_value=multiple) as read:
            with self.assertRaisesRegex(smoke.ops.ReleaseError, "RELEASE_CODE8_INSTALLED_APK_PATH"):
                smoke.verified_installed_apk(digest)
            read.assert_called_once()

    def exercise_strict_main(self, private_changed=False, ordinary_changed=True, yaml_persists=True):
        with tempfile.TemporaryDirectory() as tmp, contextlib.ExitStack() as stack:
            root = Path(tmp)
            prepared, signed, results = (root / x for x in ("prepared", "signed", "results"))
            prepared.mkdir(); signed.mkdir()
            baseline, candidate = prepared / "previous.apk", signed / "miancak-0.3.4.apk"
            with ZipFile(baseline, "w"):
                pass
            with ZipFile(candidate, "w") as apk:
                apk.writestr("assets/rime/delivery.json", "{}")
            candidate_hash = smoke.ops.file_sha(candidate)
            stable_hash = smoke.ops.file_sha(baseline)
            for name in ("app-debug.apk", "app-debug-androidTest.apk"):
                (prepared / name).write_text(name)
            (signed / "release-provenance.json").write_text(json.dumps(
                {"version": "0.3.4", "apk_sha256": candidate_hash, "source_sha": "a" * 40}))
            boot_ids = iter(("before", "after"))
            def shell(*args, **kw):
                if args == ("settings", "get", "secure", "default_input_method"):
                    return "synthetic/.Ime"
                if args == ("getprop", "ro.build.version.sdk"):
                    return "35"
                if args == ("getprop", "sys.boot_completed"):
                    return "1"
                if args == ("cat", "/proc/sys/kernel/random/boot_id"):
                    return next(boot_ids)
                return ""
            path = f"/data/user/0/{smoke.PACKAGE}/files/rime/user/pinyin_simp.userdb/CURRENT"
            baseline_store = {path: {"bytes": 2, "sha256": "f" * 64}}
            original = {"000001.ldb": "b", "LOG": "old"}
            private = {"000001.ldb": "b", "LOG": "changed"} if private_changed else original
            ordinary = {"000001.ldb": "c" if ordinary_changed else "b", "LOG": "new"}
            def replace(name, **kwargs):
                return stack.enter_context(patch.object(smoke, name, **kwargs))
            replace("RESULTS", new=results)
            replace("STABLE_CODE5_SHA256", new=stable_hash)
            replace("shell", side_effect=shell)
            replace("adb")
            replace("root")
            replace("verify_release_target")
            inactive = replace("inactive")
            installed = replace("verified_installed_apk")
            phase = replace("phase")
            replace("learning_store", side_effect=[original, private, ordinary])
            seed = replace("seed_custom_yaml")
            replace("custom_slot", side_effect=["original", "original" if yaml_persists else "changed"])
            replace("snapshot", return_value=baseline_store)
            replace("collect_failure_diagnostics")
            stack.enter_context(patch.object(smoke.subprocess, "run",
                return_value=subprocess.CompletedProcess([], 0, b"RUNNING_UNLOCKED\n", b"")))
            stack.enter_context(patch.object(smoke.ops, "verify_signed"))
            stack.enter_context(patch.object(smoke.ops, "inspect_apk", side_effect=(
                {"version": "0.3.2", "version_code": 5}, {"version": "0.3.4", "version_code": 8})))
            stack.enter_context(patch.object(smoke.signal, "signal"))
            stack.enter_context(patch.object(smoke.signal, "alarm"))
            stack.enter_context(patch.object(sys, "argv", ["smoke", "--api", "35", "--prepared", str(prepared),
                                                         "--signed", str(signed), "--code8-gates"]))
            stdout = stack.enter_context(contextlib.redirect_stdout(io.StringIO()))
            reason = ("RELEASE_CODE8_PRIVATE_INPUT_WROTE_LEARNING" if private_changed else
                      "RELEASE_CODE8_ORDINARY_INPUT_NO_LEARNING" if not ordinary_changed else
                      "RELEASE_CODE8_CUSTOM_SELECTION_AFTER_REBOOT" if not yaml_persists else None)
            if reason:
                with self.assertRaisesRegex(smoke.ops.ReleaseError, reason):
                    smoke.main()
                self.assertFalse((results / "acceptance.json").exists())
                self.assertIn(reason, stdout.getvalue())
                return
            smoke.main()
            self.assertEqual([c.args[0] for c in phase.call_args_list], [
                "prepare", "public-setup", "verify", "private-input", "ordinary-input",
                "input-ui", "yaml-import", "rebooted", "yaml-rebooted"])
            self.assertTrue(phase.call_args_list[1].kwargs["fresh_download"])
            self.assertTrue(phase.call_args_list[6].kwargs["custom_yaml"])
            self.assertEqual([c.args[0] for c in installed.call_args_list],
                             [stable_hash, candidate_hash, candidate_hash])
            self.assertEqual(inactive.call_count, 6)
            seed.assert_called_once()
            report = json.loads((results / "acceptance.json").read_text())
            for key in ("public_wanxiang_download", "shift_unselected_and_partial_and_expanded_tap",
                    "custom_yaml_activated_and_used_after_reboot",
                        "explicit_private_learning_unchanged_with_positive_control"):
                self.assertTrue(report[key])
            self.assertEqual(report["phase_log_sha256"], smoke.ops.file_sha(results / "code8-phases.jsonl"))
            with self.assertRaisesRegex(smoke.ops.ReleaseError, "RELEASE_CODE8_STALE_ACCEPTANCE"):
                smoke.main()

    def test_strict_main_passes_only_after_all_phases(self):
        self.exercise_strict_main()

    def test_private_db_change_prevents_pass(self):
        self.exercise_strict_main(private_changed=True)

    def test_ordinary_log_only_change_is_not_a_positive_control(self):
        self.exercise_strict_main(ordinary_changed=False)

    def test_custom_selection_change_on_reboot_prevents_pass(self):
        self.exercise_strict_main(yaml_persists=False)


if __name__ == "__main__":
    sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "scripts"))
    from run_with_timeout import guard_script
    guard_script(__file__)
    unittest.main()
