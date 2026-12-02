#!/usr/bin/env python3
"""Transfer only expected synthetic UI files from a verified debug test guest."""
from itertools import product
import os
from pathlib import Path
import re
import shlex
import subprocess
import sys
import tempfile
import time

PACKAGE = "org.miancak.keyboard.debug"
LIMIT = 2 * 1024 * 1024
TOTAL = 32 * 1024 * 1024
SCENARIOS = {
    "first-install": (set(f"{p}-{n}" for p, n in product(("clean-install", "reopen", "reboot"), (
        "settings-first-default", "android-keyboard-enabled", "first-visible-keyboard", "reopened-default-keyboard",
        "first-input-pending", "reopened-input-pending", "first-run-mixed-text", "settings-after-input",
        "input-after-settings", "default-landscape-left", "default-landscape-right", "default-restored-portrait",
        "manual-landscape-split", "first-run-final", "system-picker-before-selection", "environment-pixel-launcher-anr"))),
        ("png", "xml", "state.txt")),
    "upgrade": ({f"upgrade-{p}-{n}" for p,n in product(("prepare", "verify", "reboot"), ("input", "final", "picker"))}
                | {"environment-pixel-launcher-anr", "upgrade-old-retired-selection", "upgrade-baseline-enable-precondition"},
                ("png", "xml", "window.txt", "input_method.txt")),
    "word-table": ({"word-legacy-choice"} | {f"word-tables-{p}-{n}" for p,n in product(
        ("prepare", "verify", "reboot"), ("ready", "final"))} | {f"word-input-{code}-{n}" for code,n in product(
        ("nihao", "biang", "ceshi"), ("present", "disabled"))} | {
        "word-import-pinyin_simp-dict-yaml", "word-import-others-dict-yaml-rejected", "word-import-8105-dict-yaml",
        "word-import-miancak_addon-dict-yaml"}, ("png", "xml")),
}

def allowed_names(scenario):
    stems, suffixes = SCENARIOS[scenario]
    result = {stem + ("-" if suffix.endswith(".txt") else ".") + suffix
              for stem, suffix in product(stems, suffixes)}
    if scenario == "upgrade":
        result.update(f"upgrade-learning-{p}.json" for p in ("prepare", "verify", "reboot"))
    return result

def remote(serial, command, timeout):
    return subprocess.run(["adb", "-s", serial, "shell", "-T", command], capture_output=True, timeout=timeout)

def collect(scenario, serial):
    if serial != os.environ.get("ANDROID_SERIAL") or not re.fullmatch(r"emulator-[0-9]+", serial):
        return
    directory = Path("test-results/device")
    if directory.parent.is_symlink() or directory.is_symlink():
        return
    directory.mkdir(exist_ok=True)
    deadline = time.monotonic() + 15
    prefix = ["adb", "-s", serial]
    features = subprocess.run(prefix + ["features"], capture_output=True, timeout=2)
    if features.returncode or features.stderr or b"shell_v2" not in re.split(rb"[,\s]+", features.stdout):
        return
    result = remote(serial, shlex.join(["run-as", PACKAGE, "sh", "-c",
        'test ! -L files && test ! -L files/test-results && ls -1 files/test-results']), 2)
    if result.returncode or result.stderr or len(result.stdout) > 8192:
        return
    names = allowed_names(scenario).intersection(result.stdout.decode("ascii", errors="ignore").splitlines())
    total = 0
    for name in sorted(names, key=lambda name: (not name.startswith("upgrade-learning-"), name)):
        remaining = deadline - time.monotonic()
        if remaining <= .1 or total >= TOTAL:
            return
        path = directory / name
        if path.exists() or path.is_symlink():
            continue
        guest = "files/test-results/" + name
        bound = min(LIMIT, TOTAL-total)
        command = shlex.join(["run-as", PACKAGE, "sh", "-c",
            'test ! -L "$1" && test -f "$1" && head -c "$2" "$1"', "copy-evidence", guest, str(bound+1)])
        with tempfile.TemporaryFile() as data, tempfile.TemporaryFile() as err:
            try:
                status = subprocess.run(prefix + ["shell", "-T", command], stdout=data, stderr=err, timeout=min(2, remaining))
            except subprocess.TimeoutExpired:
                continue
            size = data.tell()
            if status.returncode or err.tell() or not 0 < size <= bound:
                continue
            data.seek(0); content = data.read(bound+1)
            if name.endswith(".png") and not content.startswith(bytes.fromhex("89504e470d0a1a0a")):
                continue
            if name.endswith(".xml") and not content.lstrip().startswith((b"<?xml ", b"<hierarchy")):
                continue
            with path.open("xb") as dest:
                dest.write(content)
            total += size

if __name__ == "__main__":
    from run_with_timeout import guard_script
    guard_script(__file__)
    if len(sys.argv) == 3 and sys.argv[1] in SCENARIOS:
        try:
            collect(*sys.argv[1:])
        except (OSError, subprocess.TimeoutExpired):
            pass
