"""Hash only verified app-private bytes in the existing disposable test guest."""
import hashlib
import json
from pathlib import Path
import re
import shlex
import subprocess
import sys

PACKAGE = "org.miancak.keyboard.debug"
INDEX = "files/word-learning-index.txt"
PHASES = {"before-install", "after-install", "before-reboot", "after-reboot"}


def require(ok, message):
    if not ok:
        raise ValueError(message)


def snapshot(serial, run=subprocess.run):
    require(re.fullmatch(r"emulator-[0-9]+", serial), "unrecognized emulator")
    adb = ["adb", "-s", serial]
    def command(*args):
        p = run([*adb,*args], capture_output=True, timeout=30)
        require(p.returncode == 0 and not p.stderr, "checked ADB read failed")
        return p.stdout
    require("shell_v2" in re.split(r"[,\s]+",command("features").decode("ascii")), "shell-v2 required")
    def read(path):
        return command("shell","-T",shlex.join(("run-as",PACKAGE,"cat",path)))
    raw = read(INDEX)
    require(0 < len(raw) <= 1024 * 1024 and raw.endswith(b"\n"), "invalid learning index")
    paths = raw[:-1].decode("ascii").split("\n")
    require(len(paths) == len(set(paths)), "duplicate learning path")
    values = {}
    for path in paths:
        require(path.startswith("files/rime/user/") and re.fullmatch(r"[A-Za-z0-9_./-]+",path)
                and all(part not in ("",".","..") for part in path.split("/")), "invalid learning path")
        data = read(path)
        values[path] = {"bytes":len(data),"sha256":hashlib.sha256(data).hexdigest()}
    require(values and any(value["bytes"] > 0 for value in values.values()), "no real learning bytes")
    return values


if __name__ == "__main__":
    from run_with_timeout import guard_script
    guard_script(__file__)
    serial, phase = sys.argv[1:]
    require(phase in PHASES, "invalid phase")
    values = snapshot(serial)
    Path("test-results", "learning-" + phase + ".json").write_text(json.dumps(values, sort_keys=True, indent=2) + "\n")
