#!/usr/bin/env python3
"""Actual signed APK installation, input, data preservation and real reboot."""
from __future__ import annotations
import argparse
from contextlib import contextmanager
import hashlib
import json
import math
import os
from pathlib import Path
import re
import selectors
import shlex
import signal
import subprocess
import tempfile
import sys
import time
from zipfile import ZipFile
import release_ops as ops

PACKAGE = ops.PACKAGE
RESULTS = Path("test-results/release")
DIAGNOSTIC_SECONDS = 25
DIAGNOSTIC_PROBE_SECONDS = 3
DIAGNOSTIC_READ_LIMIT = 512 * 1024
DIAGNOSTIC_FILE_LIMIT = 64 * 1024
DIAGNOSTIC_REMOTE_STATUS = "MIANCAK_DIAGNOSTIC_EXIT="

def diagnostic_remote_command(script, arguments=()):
    """One explicitly quoted, non-PTY command, with a legacy-adb-safe status.

    shell v1 and exec-out do not convey the remote exit code. The fixed
    trailer distinguishes an unreadable probe from an empty successful read.
    Scripts are static read-only probes; only allowlisted trace paths vary.
    """
    script = ('{ ' + script + '; } 2>&1; diagnostic_status=$?; '
              'printf "\\n' + DIAGNOSTIC_REMOTE_STATUS + '%s\\n" "$diagnostic_status"')
    return "sh -c " + shlex.quote(script) + " diagnostic-read" + "".join(
        " " + shlex.quote(argument) for argument in arguments)

def diagnostic_remote_output(text, record):
    record = dict(record)
    marker = re.search(r"\r?\n" + re.escape(DIAGNOSTIC_REMOTE_STATUS) + r"([0-9]{1,3})\r?\n\Z", text)
    if not marker or int(marker[1]) > 255:
        if record["status"] == "captured":
            record.update(status="unavailable", reason="remote-status-missing-or-invalid")
        return text, record
    text = text[:marker.start()]
    record["remote_returncode"] = int(marker[1])
    if record["status"] == "captured":
        if record["remote_returncode"]:
            record["status"] = "remote-error"
        # dumpsys can return zero even when the service rejects its command.
        elif re.search(r"(?m)^(?:Bad activity command, or no activities match:|Can't find service:|"
                       r"Permission Denial:|DUMP TIMEOUT|Error dumping service info:|"
                       r"(?:/system/bin/)?sh:|ls:|cat:|/data/anr:)", text):
            record.update(status="unavailable", reason="remote-error-response")
    return text, record

def diagnostic_capture(command, timeout, limit=DIAGNOSTIC_READ_LIMIT, *, on_chunk=None):
    """Bound the host adb reader too; never signal or restart an app/guest."""
    end = time.monotonic() + timeout
    output = bytearray()
    result = {"status": "unavailable", "truncated": False}
    process = None
    try:
        process = subprocess.Popen(command, stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
        with selectors.DefaultSelector() as ready:
            ready.register(process.stdout, selectors.EVENT_READ)
            while True:
                remaining = end - time.monotonic() - .1  # reserve bounded host-child cleanup
                if remaining <= 0 or not ready.select(remaining):
                    result["status"] = "timeout"
                    break
                chunk = os.read(process.stdout.fileno(), min(8192, limit + 1 - len(output)))
                if not chunk:
                    code = process.wait(timeout=max(0, end - time.monotonic()))
                    result.update(status="captured" if code == 0 else "command-error", returncode=code)
                    break
                output.extend(chunk)
                if on_chunk is not None:
                    on_chunk(chunk)
                if len(output) > limit:
                    result.update(status="output-limit", truncated=True)
                    break
    except subprocess.TimeoutExpired:
        result["status"] = "timeout"
    except (OSError, ValueError) as error:
        result.update(status="unavailable", error_type=type(error).__name__)
    finally:
        if process is not None:
            if process.poll() is None:
                process.kill()  # the local adb reader only, not a device process
            try:
                process.wait(timeout=max(0, end - time.monotonic()))
            except subprocess.TimeoutExpired:
                pass
            if process.stdout is not None:
                process.stdout.close()
    result["read_bytes"] = min(len(output), limit)
    return bytes(output[:limit]).decode("utf-8", errors="replace"), result

def diagnostic_directory():
    """Do not follow result-directory symlinks or accept another destination."""
    root = Path.cwd().absolute()
    expected = root / "test-results/release"
    if RESULTS.absolute() != expected:
        raise ValueError("diagnostic destination must be test-results/release")
    current = root
    for component in ("test-results", "release", "failure-diagnostics"):
        current /= component
        if current.is_symlink():
            raise ValueError("diagnostic destination is a symlink")
        current.mkdir(exist_ok=True)
    return current

def diagnostic_write(directory, name, text):
    if not re.fullmatch(r"[a-z][a-z0-9-]*\.(?:txt|json)", name):
        raise ValueError("invalid diagnostic filename")
    data = text.encode("utf-8", errors="replace")
    truncated = len(data) > DIAGNOSTIC_FILE_LIMIT
    if truncated:
        marker = b"\n[diagnostic output truncated]\n"
        data = data[:DIAGNOSTIC_FILE_LIMIT - len(marker)].decode("utf-8", errors="ignore").encode() + marker
    fd = os.open(directory / name, os.O_WRONLY | os.O_CREAT | os.O_TRUNC | os.O_NOFOLLOW, 0o600)
    with os.fdopen(fd, "wb") as output:
        output.write(data)
    return len(data), truncated

def focused_diagnostic(text, extra_pattern=None):
    """Bound local app-related context; this is not personal-data redaction."""
    lines = text.splitlines()
    pattern = re.escape(PACKAGE) + r"(?=[:/\s.})]|$)"
    if extra_pattern:
        pattern += "|" + extra_pattern
    indexes = set()
    for index, line in enumerate(lines):
        if re.search(pattern, line):
            indexes.update(range(max(0, index - 3), min(len(lines), index + 16)))
    return "\n".join(lines[index] for index in sorted(indexes)) + ("\n" if indexes else "")

def matching_anr_traces(text):
    """Keep this app's blocks locally; app stacks are not a public-data sanitizer."""
    result = []
    for block in re.split(r"(?m)(?=^----- pid [0-9]+ at )", text):
        if not block.startswith("----- pid "):
            continue
        command = re.search(r"(?m)^Cmd line: ([^\r\n]+)\r?$", block)
        if command and re.fullmatch(re.escape(PACKAGE) + r"(?::[A-Za-z0-9_.-]+)?", command[1].strip()):
            end = re.search(r"(?m)^----- end [0-9]+ -----\s*$", block)
            result.append(block[:end.end()] if end else block)
    return "\n".join(result)

def collect_failure_diagnostics(api, failure):
    """Read-only, failure-only evidence from named disposable release guests.

    This cannot turn an unavailable probe or a failed APK gate into a pass.
    All commands share a small ceiling and the existing outer watchdog.
    """
    started = time.monotonic()
    deadline = started + DIAGNOSTIC_SECONDS
    inherited = os.environ.get("MIANCAK_TIMEOUT_DEADLINE")
    if inherited:
        try:
            inherited = float(inherited)
            deadline = min(deadline, inherited) if math.isfinite(inherited) else started
        except ValueError:
            deadline = started
    directory = diagnostic_directory()
    report = {"scope": "unverified", "acceptance_result": "failed",
              "failure_type": type(failure).__name__, "probes": {}}
    if isinstance(failure, ops.ReleaseError) and re.fullmatch(r"[A-Z0-9_]{1,100}", str(failure)):
        report["failure_code"] = str(failure)

    def probe(name, command, transform=None, limit=DIAGNOSTIC_READ_LIMIT, remote=False, expected=None):
        remaining = deadline - time.monotonic()
        if remaining <= .1:
            text, record = "", {"status": "budget-exhausted", "truncated": False, "read_bytes": 0}
        else:
            try:
                text, record = diagnostic_capture(command, min(DIAGNOSTIC_PROBE_SECONDS, remaining), limit)
            except subprocess.TimeoutExpired:
                text, record = "", {"status": "timeout", "truncated": False, "read_bytes": 0}
            except Exception as error:
                text, record = "", {"status": "unavailable", "error_type": type(error).__name__,
                                     "truncated": False, "read_bytes": 0}
        if remote:
            text, record = diagnostic_remote_output(text, record)
        if expected is not None and record["status"] == "captured" and not re.search(expected, text):
            record.update(status="unavailable", reason="unexpected-response")
        report["probes"][name] = record
        if transform is not None:
            content = transform(text)
            record["content"] = ("matching-context" if content else "no-matching-context"
                                 if record["status"] == "captured" and not record["truncated"] else "unavailable")
            record["file"] = name + ".txt"
            record["bytes"], clipped = diagnostic_write(directory, record["file"], content)
            record["truncated"] = record["truncated"] or clipped
        return text, record

    try:
        serial, state = probe("serial", ["adb", "get-serialno"], limit=128)
        serial = serial.strip()
        if state["status"] != "captured" or not re.fullmatch(r"emulator-[0-9]+", serial):
            report["scope"] = "refused-or-unavailable-emulator"
            return report
        prefix = ["adb", "-s", serial]
        name, state = probe("avd", prefix + ["emu", "avd", "name"], limit=256)
        name = name.splitlines()[0].strip() if name.splitlines() else ""
        if state["status"] != "captured" or api not in (23, 35) or name not in (
                "miancak-release-" + str(api), "miancak-release-rehearsal-" + str(api)):
            report["scope"] = "refused-or-unavailable-named-guest"
            return report
        report.update(scope="named-synthetic-release-guest", api=api)

        def remote_probe(name, script, transform=None, limit=DIAGNOSTIC_READ_LIMIT, arguments=(), expected=None):
            return probe(name, prefix + ["exec-out", diagnostic_remote_command(script, arguments)],
                         transform, limit, remote=True, expected=expected)

        # AOSP 6 ActivityManagerService.dump has no lastanr command or retained
        # last-ANR summary. Do not replace it with a broad activity/process dump.
        if api == 23:
            report["probes"]["last-anr"] = {"status": "unsupported", "reason": "aosp-6-no-lastanr-command",
                "truncated": False, "read_bytes": 0, "content": "unavailable"}
        else:
            remote_probe("last-anr", "dumpsys activity lastanr", focused_diagnostic,
                         expected=r"(?m)^ACTIVITY MANAGER LAST ANR(?:\s|$)")
        # Prefer existing app stacks before potentially stalled system dumps.
        # AOSP 6 toolbox ls accepts neither -1 nor -t. Its plain listing is
        # newline-delimited; exec-out avoids PTY formatting on either API.
        listing, state = remote_probe("anr-files", "ls /data/anr" if api == 23 else "ls -1t /data/anr",
                                      lambda text: text, limit=4096)
        state["content"] = "listing-output" if state["status"] == "captured" and not state["truncated"] else "unavailable"
        if state["status"] == "captured" and not state["truncated"]:
            names = [line for line in listing.splitlines()
                     if re.fullmatch(r"(?:traces\.txt(?:\.[A-Za-z0-9_-]+)?|anr_[A-Za-z0-9_.-]+)", line)]
            names = list(dict.fromkeys(names))
            if "traces.txt" in names:
                names.remove("traces.txt"); names.insert(0, "traces.txt")
            state["eligible_files"] = len(names)
            state["listing_lines"] = len(listing.splitlines())
            for index, name in enumerate(names):
                if index >= 2:
                    break
                # The basename was allowlisted. Refuse a symlink, and never
                # use a guest-provided path as a local output filename.
                remote_probe("app-anr-trace-" + str(index + 1), 'test ! -L "$1" && cat "$1"',
                             matching_anr_traces, arguments=("/data/anr/" + name,))
        remote_probe("activities", "dumpsys activity activities " + PACKAGE, focused_diagnostic,
                     expected=r"(?m)^ACTIVITY MANAGER ACTIVITIES(?:\s|$)")
        remote_probe("windows", "dumpsys window windows",
              lambda text: focused_diagnostic(text, r"mCurrentFocus=|mFocusedApp="),
              expected=r"(?m)^WINDOW MANAGER WINDOWS(?:\s|$)")
        remote_probe("system-log", shlex.join(["logcat", "-b", "system", "-b", "main", "-d", "-v", "threadtime", "-t", "300",
              "ActivityManager:I", "ActivityTaskManager:I", "WindowManager:I", "InputDispatcher:I",
              "InputManager-JNI:I", "AndroidRuntime:E", "*:S"]),
              lambda text: focused_diagnostic(text, r"\bInputDispatcher\s*:|\bInputManager-JNI\s*:"))
        remote_probe("event-log", shlex.join(["logcat", "-b", "events", "-d", "-v", "threadtime", "-t", "300",
              "am_anr:I", "am_crash:I", "am_proc_died:I", "am_create_activity:I", "am_resume_activity:I",
              "am_pause_activity:I", "am_finish_activity:I", "*:S"]), focused_diagnostic)
    finally:
        report["seconds"] = round(time.monotonic() - started, 3)
        diagnostic_write(directory, "manifest.json", json.dumps(report, sort_keys=True, indent=2) + "\n")
    return report

def adb(*args, timeout=45, check=True):
    result = subprocess.run(["adb", *args], capture_output=True, timeout=timeout)
    if check and result.returncode:
        raise ops.ReleaseError("RELEASE_ADB")
    return result.stdout

def shell(*args, **kwargs):
    return adb("shell", *args, **kwargs).decode("utf-8", errors="replace").strip()

def inactive():
    shell("ime", "set", original_ime)
    shell("am", "force-stop", PACKAGE)

def root():
    adb("root")
    adb("wait-for-device", timeout=120)
    ops.require(shell("id", "-u") == "0", "RELEASE_TEST_ROOT_UNAVAILABLE")

def snapshot_command(*args):
    """Shell-v2 without a PTY: preserve binary stdout and verify remote status."""
    return subprocess.run(["adb", "shell", "-T", shlex.join(args)],
                          capture_output=True, timeout=45)

def snapshot_root(directory, *, optional):
    result = snapshot_command("find", directory, "-type", "f", "-print0")
    if result.returncode:
        # An optional preference area may never have been created. Do not
        # treat denied, partial, overflowing or otherwise failed reads as absence.
        missing = {"find: " + directory + ": No such file or directory\n",
                   "find: '" + directory + "': No such file or directory\n"}
        if optional and not result.stdout and result.stderr.decode("ascii", errors="replace") in missing:
            return []
        raise ops.ReleaseError("RELEASE_TEST_DATA_ENUMERATION")
    ops.require(not result.stderr, "RELEASE_TEST_DATA_ENUMERATION")
    if not result.stdout:
        return []
    ops.require(result.stdout.endswith(b"\0"), "RELEASE_TEST_DATA_ENUMERATION")
    paths = []
    for raw in result.stdout[:-1].split(b"\0"):
        path = raw.decode("ascii", errors="replace")
        ops.require(path.startswith(directory + "/")
                    and re.fullmatch(r"[A-Za-z0-9_./-]+", path)
                    and not any(part in ("", ".", "..") for part in path[1:].split("/")),
                    "RELEASE_TEST_DATA_PATH")
        paths.append(path)
    return paths

def snapshot(name):
    """Read app-private bytes into host memory; persist only local paths/counts/hashes.

    Preservation comparisons use the complete map. Public staging excludes its
    per-file paths/hashes and never receives the raw preference/learning bytes.
    """
    features = adb("features").decode("ascii", errors="replace")
    ops.require("shell_v2" in set(re.split(r"[,\s]+", features.strip())), "RELEASE_TEST_ADB_SHELL_V2")
    roots = [("/data/user/0/" + PACKAGE + "/files/rime/user", False),
             ("/data/user/0/" + PACKAGE + "/shared_prefs", True),
             ("/data/user_de/0/" + PACKAGE + "/shared_prefs", True)]
    paths = [p for directory, optional in roots for p in snapshot_root(directory, optional=optional)]
    values = {}
    for path in sorted(set(paths)):
        result = snapshot_command("cat", path)
        ops.require(result.returncode == 0 and not result.stderr, "RELEASE_TEST_DATA_READ")
        data = result.stdout
        values[path] = {"bytes": len(data), "sha256": hashlib.sha256(data).hexdigest()}
    ops.require(any(".userdb" in path and value["bytes"] > 0 for path, value in values.items()),
                "RELEASE_LEARNING_NOT_PERSISTED")
    ops.require(any("/shared_prefs/" in path for path in values), "RELEASE_PREFS_NOT_PERSISTED")
    ops.write_json(RESULTS / (name + ".json"), values)
    return values

def legacy_rime_snapshot(values):
    root = "/data/user/0/" + PACKAGE + "/files/rime/user/pinyin_simp.userdb/"
    return {path: record for path, record in values.items() if path.startswith(root)}

def require_legacy_rime_preserved(reference, observed, *, after_reboot=False):
    code = "RELEASE_LEGACY_RIME_CHANGED_AFTER_REBOOT" if after_reboot else "RELEASE_LEGACY_RIME_CHANGED_ON_FIRST_USE"
    ops.require(legacy_rime_snapshot(observed) == reference, code)

def split_resources(apk):
    with ZipFile(apk) as archive:
        return 'assets/rime/delivery.json' in archive.namelist()

CODE8_PHASES = {"input-ui", "public-setup", "private-input", "ordinary-input", "yaml-import", "yaml-rebooted"}
RELEASE_PHASES = {"prepare", "verify", "rebooted"} | CODE8_PHASES
RELEASE_MARKERS = {"launcher-ready", "preferences-verified",
                   "offline-chinese-committed", "offline-english-committed",
                   "public-pack-downloaded", "online-setup-ready", "private-committed", "ordinary-committed",
                   "private-editor-ready", "ordinary-editor-ready", "shift-unselected-raw", "shift-partial-raw",
                   "partial-prefix-expanded", "partial-prefix-compact", "expanded-candidate-committed",
                   "yaml-simplified-baseline", "yaml-picker-returned", "yaml-selected", "yaml-activated",
                   "yaml-traditional-committed"}
CACHE_LIMIT = 2 * 1024 * 1024

def phase_markers(text, start_epoch):
    found = []
    for line in text.splitlines():
        match = re.fullmatch(r"(\d+\.\d+)\s+(\d+)\s+\d+\s+I\s+MiancakReleaseTest\s*:\s*([a-z-]+)", line.strip())
        if match and float(match[1]) >= start_epoch and match[3] in RELEASE_MARKERS:
            found.append({"epoch": match[1], "pid": int(match[2]), "stage": match[3]})
    return found

def recent_exits(text, package, start, end):
    """Keep only exact process records whose guest wall time is in this phase."""
    found = []
    for line in text.splitlines():
        stamp = re.search(r"\btimestamp=(\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}\.\d+)", line)
        values = {
            "pid": re.search(r"\bpid=(\d+)", line),
            "reason": re.search(r"\breason=(\d+)", line),
            "process": re.search(r"\bprocess=([^\s]+)", line),
        }
        if stamp and all(values.values()) and values["process"][1] == package and start <= stamp[1] <= end:
            found.append({"timestamp": stamp[1], "pid": int(values["pid"][1]),
                          "reason_code": int(values["reason"][1])})
    return found

def read_release_cache(serial, name, deadline):
    if not re.fullmatch(r"emulator-[0-9]+", serial) or not re.fullmatch(
            r"(prepare|verify|rebooted|input-ui|public-setup|private-input|ordinary-input|yaml-import|yaml-rebooted)-(final|actual-release-input)\.(png|xml)", name):
        raise ValueError("invalid release cache request")
    remaining = deadline - time.monotonic()
    if remaining <= .1:
        return None
    relative = "cache/release-results/" + name
    script = ('test ! -L cache && test ! -L cache/release-results && test -f "$1" && '
              'test ! -L "$1" && head -c "$2" "$1"')
    command = shlex.join(["run-as", PACKAGE + ".debug", "sh", "-c", script,
                          "private-cache-read", relative, str(CACHE_LIMIT + 1)])
    with tempfile.TemporaryFile() as out, tempfile.TemporaryFile() as err:
        result = subprocess.run(["adb", "-s", serial, "shell", "-T", command],
                                stdout=out, stderr=err, timeout=min(3, remaining))
        if result.returncode or err.tell() or not 0 < out.tell() <= CACHE_LIMIT:
            return None
        out.seek(0)
        data = out.read(CACHE_LIMIT + 1)
    if name.endswith(".png") and not data.startswith(bytes.fromhex("89504e470d0a1a0a")):
        return None
    if name.endswith(".xml") and not data.lstrip().startswith((b"<?xml ", b"<hierarchy")):
        return None
    return data

def collect_phase_details(name, test_clock, unexpected):
    # Only called after the signed driver verified a named, empty emulator
    # and installed its exact debug target. Never publish the raw captures.
    serial = os.environ.get("ANDROID_SERIAL", "")
    if name not in RELEASE_PHASES or not re.fullmatch(r"emulator-[0-9]+", serial):
        return
    directory = diagnostic_directory()
    if test_clock:
        epoch, _, start = test_clock.partition("|")
        wall = r"\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}"
        if epoch.isdecimal() and re.fullmatch(wall, start):
            report = {"phase": name, "markers": [], "exits": {}}
            prefix = ["adb", "-s", serial]
            if unexpected:
                end = shell("date", shlex.quote("+%Y-%m-%d %H:%M:%S"), timeout=2)
                if re.fullmatch(wall, end):
                    for package in (PACKAGE + ".debug", PACKAGE):
                        output, state = diagnostic_capture(prefix + ["shell", "-T", "dumpsys",
                            "activity", "exit-info", package], 3, 256 * 1024)
                        if state["status"] == "captured" and not state.get("truncated"):
                            report["exits"][package] = recent_exits(output, package, start + ".000", end + ".999")
            output, state = diagnostic_capture(prefix + ["logcat", "-d", "-v", "epoch", "-t", "500",
                "MiancakReleaseTest:I", "*:S"], 3, 128 * 1024)
            if state["status"] == "captured" and not state.get("truncated"):
                report["markers"] = phase_markers(output, int(epoch))
                if report["markers"]:
                    last = report["markers"][-1]["stage"]
                    print("RELEASE_LAST_UI_STAGE " + name + " " + last, flush=True)
            if unexpected and report["exits"]:
                reasons = sorted({entry["reason_code"] for rows in report["exits"].values() for entry in rows})
                if reasons:
                    print("RELEASE_GUEST_EXIT_REASONS " + name + " " + ",".join(map(str, reasons)), flush=True)
            diagnostic_write(directory, name + "-test-window.json", json.dumps(report, sort_keys=True) + "\n")
    features, status = diagnostic_capture(["adb", "-s", serial, "features"], 2, 4096)
    if status["status"] != "captured" or status.get("truncated") or "shell_v2" not in set(re.split(r"[,\s]+", features)):
        return
    deadline = time.monotonic() + 8
    for suffix in ("actual-release-input.png", "actual-release-input.xml", "final.png", "final.xml"):
        filename = name + "-" + suffix
        try:
            payload = read_release_cache(serial, filename, deadline)
            if payload is not None:
                with (directory / filename).open("xb") as dst:
                    dst.write(payload)
        except (OSError, subprocess.TimeoutExpired):
            continue

SIGNED_SETUP_TIMEOUT = 1440  # Includes the 1260 s UI ceiling, startup and cleanup.
SIGNED_SETUP_STAGES = re.compile(rb"INSTRUMENTATION_STATUS: miancak_stage=signed-setup-"
    rb"(network|tapped|transfer-(?:[0-9]0|93|100)|unpacking|staged|validating|stopping|ready|offline|"
    rb"terminal-(?:unavailable|integrity|space|cancelled|failed))\r?")


def capture_signed_setup(command):
    """Keep a bounded local transcript; stream only known statuses to the turn."""
    pending, emitted = b"", set()
    def progress(chunk):
        nonlocal pending
        data = (pending + chunk).split(b"\n")
        pending = data.pop()
        for line in data:
            match = SIGNED_SETUP_STAGES.fullmatch(line)
            if match:
                stage = match[1].decode("ascii")
                if stage not in emitted:
                    emitted.add(stage)
                    print("RELEASE_SIGNED_WANXIANG " + stage, flush=True)
    text, state = diagnostic_capture(["adb", "shell", "-T", shlex.join(command)], SIGNED_SETUP_TIMEOUT,
                                     512 * 1024, on_chunk=progress)
    return text, state, emitted


def phase(name, *, setup_resources=False, fresh_download=False, custom_yaml=False, code8=False):
    ops.require(name in RELEASE_PHASES, "RELEASE_TEST_PHASE")
    shell("ime", "enable", PACKAGE + "/juloo.keyboard2.Keyboard2")
    shell("ime", "set", PACKAGE + "/juloo.keyboard2.Keyboard2")
    setup = ["-e", "releaseSetup", "true"] if setup_resources else []
    if fresh_download:
        ops.require(code8 and name == "public-setup" and setup_resources, "RELEASE_TEST_DOWNLOAD_PHASE")
        setup += ["-e", "releaseFreshDownload", "true"]
    if code8:
        setup += ["-e", "releaseCode8", "true"]
    if custom_yaml:
        ops.require(code8 and name == "yaml-import", "RELEASE_TEST_YAML_PHASE")
        setup += ["-e", "releaseYamlSha", hashlib.sha256(CUSTOM_YAML).hexdigest()]
    test_clock = ""
    try:
        test_clock = shell("date", shlex.quote("+%s|%Y-%m-%d %H:%M:%S"), timeout=2)
    except Exception:
        pass
    text = ""
    failed_instrumentation = True
    setup_stream = None
    try:
        command = ["am", "instrument", "-w", "-e", "class", "juloo.keyboard2.ReleaseApkTest",
                   "-e", "releasePhase", name, *setup,
                   PACKAGE + ".debug.test/androidx.test.runner.AndroidJUnitRunner"]
        if fresh_download:
            text, state, observed = capture_signed_setup(command)
            setup_stream = (state, observed)
        else:
            text = shell(*command, timeout=600)
        failed_instrumentation = (setup_stream is not None and setup_stream[0]["status"] != "captured"
                                  or bool(re.search(r"FAILURES|INSTRUMENTATION_FAILED|Process crashed|shortMsg=", text)))
    finally:
        try:
            collect_phase_details(name, test_clock, failed_instrumentation)
        except Exception:
            print("Optional local release phase diagnostics unavailable", file=sys.stderr)
    (RESULTS / (name + ".log")).write_text(text)
    passed = "OK (1 test)" in text and not re.search(
        r"FAILURES|INSTRUMENTATION_FAILED|Process crashed|shortMsg=", text)
    if setup_stream is not None:
        state, observed = setup_stream
        failure = next((x for x in sorted(observed) if x.startswith("terminal-")), None)
        ops.require(failure is None, "RELEASE_SIGNED_WANXIANG_" + (failure or "").upper().replace("-", "_"))
        ops.require(state["status"] == "captured" and state.get("returncode") == 0
                    and not state.get("truncated"), "RELEASE_SIGNED_WANXIANG_TRANSPORT")
        passed = passed and {"network", "tapped", "ready", "offline"} <= observed
    if code8:
        passed = passed and re.findall(r"(?m)^INSTRUMENTATION_STATUS: miancakSignedPhase=([^\r\n]+)", text) == [name]
    if not passed:
        # Raw instrumentation text remains local behind the console boundary.
        print("FAIL: RELEASE_INPUT_PHASE", flush=True)
    ops.require(passed, "RELEASE_INPUT_" + name.upper().replace("-", "_"))
    print("PASS: ACTUAL_SIGNED_APK_" + name.upper(), flush=True)


CUSTOM_YAML = b"# Synthetic release acceptance\npatch:\n  'switches/@7/reset': 1\n"
CUSTOM_NAME = "wanxiang.custom.yaml"
CUSTOM_SOURCE = "/sdcard/Download/" + CUSTOM_NAME
STABLE_CODE5_SHA256 = "74e884ef6465c96b57daa174ae5f5ce585f2c55417b591c76b8b77f212684bd5"

def read_guest_file(path):
    result = snapshot_command("cat", path)
    ops.require(result.returncode == 0 and not result.stderr, "RELEASE_TEST_DATA_READ")
    return result.stdout

def seed_custom_yaml():
    # Only the file picker's public directory on the guarded disposable guest.
    # Never write production preferences, catalog, selection or learning files.
    command = "mkdir -p /sdcard/Download && set -C && printf %s " + shlex.quote(
        CUSTOM_YAML.decode("ascii")) + " > " + CUSTOM_SOURCE
    result = snapshot_command("sh", "-c", command)
    ops.require(result.returncode == 0 and not result.stdout and not result.stderr,
                "RELEASE_CODE8_CUSTOM_SOURCE_CREATE")
    ops.require(read_guest_file(CUSTOM_SOURCE) == CUSTOM_YAML, "RELEASE_CODE8_CUSTOM_SOURCE_BYTES")
    shell("am", "broadcast", "-a", "android.intent.action.MEDIA_SCANNER_SCAN_FILE",
          "-d", "file://" + CUSTOM_SOURCE)

def custom_slot():
    root = "/data/user/0/" + PACKAGE + "/files/rime/word-tables"
    patch_id = hashlib.sha256(CUSTOM_NAME.encode("ascii") + b"\0" + CUSTOM_YAML).hexdigest()
    source = root + "/config-patches/" + patch_id + "/source.custom.yaml"
    ops.require(read_guest_file(source) == CUSTOM_YAML, "RELEASE_CODE8_CUSTOM_ORIGINAL")
    current = json.loads(read_guest_file(root + "/selection.json"))["current"]
    slot = current.get("slot", "")
    ops.require(current.get("base") == "bundled" and current.get("patches") == [patch_id] and
                re.fullmatch(r"[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}", slot),
                "RELEASE_CODE8_CUSTOM_SELECTION")
    return slot

def learning_store():
    # The known split production setup must use the Wanxiang teaching store,
    # not the legacy .userdb retained from the v0.3.2 baseline.
    root = "/data/user/0/" + PACKAGE + "/files/rime/user/wanxiang.userdb"
    paths = sorted(snapshot_root(root, optional=False))
    result = {p: hashlib.sha256(read_guest_file(p)).hexdigest() for p in paths}
    ops.require(any(x != hashlib.sha256(b"").hexdigest() for x in learning_payload(result).values()),
                "RELEASE_CODE8_LEARNING_STORE_EMPTY")
    return result

def learning_payload(values):
    # For the positive control, bookkeeping (opening/closing the DB) alone is
    # not evidence. Require actual LevelDB table or write-ahead log changes.
    return {p: digest for p, digest in values.items() if re.fullmatch(
        r"[0-9]+\.(?:log|ldb|sst)", p.rsplit("/", 1)[-1])}

def verified_installed_apk(expected_hash):
    result = snapshot_command("pm", "path", PACKAGE)
    match = re.fullmatch(rb"package:(/data/app/[A-Za-z0-9_./~+=-]+/base\.apk)\r?\n", result.stdout)
    ops.require(result.returncode == 0 and not result.stderr and match is not None,
                "RELEASE_CODE8_INSTALLED_APK_PATH")
    path = match[1].decode("ascii")
    ops.require(not any(x in {"", ".", ".."} for x in path[1:].split("/")), "RELEASE_CODE8_INSTALLED_APK_PATH")
    readback = snapshot_command("sha256sum", path)
    ops.require(readback.returncode == 0 and not readback.stderr and
                readback.stdout.decode("ascii", errors="replace").split() == [expected_hash, path],
                "RELEASE_CODE8_INSTALLED_APK_DIGEST")

@contextmanager
def code8_stage(name, enabled, *, identity=None):
    """Flush redacted, ordered outcomes as the test progresses in one guest."""
    if not enabled:
        yield
        return
    started = time.monotonic()
    def record(status, error=None):
        event = {"phase": name, "status": status, "seconds": round(time.monotonic() - started, 2)}
        if identity is not None:
            event["apk_sha256"] = identity
        if error is not None:
            event["reason"] = str(error) if isinstance(error, ops.ReleaseError) and re.fullmatch(
                r"[A-Z0-9_]{1,100}", str(error)) else type(error).__name__
        line = json.dumps(event, sort_keys=True)
        print("RELEASE_STAGE " + line, flush=True)
        with (RESULTS / "code8-phases.jsonl").open("a", encoding="ascii") as record:
            record.write(line + "\n")
            record.flush()
            os.fsync(record.fileno())
    record("started")
    try:
        yield
    except BaseException as error:
        try:
            record("failed", error)
        except (OSError, ops.ReleaseError):
            pass  # Keep the primary failure even if the evidence sink is unavailable.
        raise
    else:
        record("passed")

def verify_release_target(api):
    """Read-only identity/empty-install guard before IME, root or app data access."""
    ops.require(os.environ.get('MIANCAK_TEST_DISPOSABLE_GUEST') == 'true', 'RELEASE_TARGET_DISPOSABLE_REQUIRED')
    def read(*args):
        text, state = diagnostic_capture(['adb', *args], 10, 4096)
        ops.require(state['status'] == 'captured' and not state.get('truncated'), 'RELEASE_TARGET_UNAVAILABLE')
        return text.strip()
    serial = read('get-serialno')
    ops.require(re.fullmatch(r'emulator-[0-9]+', serial), 'RELEASE_TARGET_SERIAL')
    def guest(*args): return read('-s', serial, *args)
    name = guest('emu', 'avd', 'name').splitlines()[0]
    ops.require(api == 35 and name in ('miancak-release-'+str(api), 'miancak-release-rehearsal-'+str(api)),
                'RELEASE_TARGET_AVD')
    ops.require(guest('shell', 'getprop', 'ro.kernel.qemu') == '1' and
                guest('shell', 'getprop', 'ro.build.version.sdk') == str(api), 'RELEASE_TARGET_API')
    text, state = diagnostic_capture(['adb', '-s', serial, 'exec-out',
        diagnostic_remote_command('pm list packages ' + PACKAGE)], 10, 4096)
    # Do not strip the result. Require complete canonical status and no package,
    # error or whitespace bytes; shell-v1 host success alone is ambiguous.
    ops.require(state['status'] == 'captured' and state.get('returncode') == 0
                and not state.get('truncated') and re.fullmatch(
                    r'\r?\n' + re.escape(DIAGNOSTIC_REMOTE_STATUS) + r'0\r?\n', text),
                'RELEASE_TARGET_PREEXISTING_OR_UNAVAILABLE_APP')
    os.environ['ANDROID_SERIAL'] = serial

def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--prepared", default="prepared")
    parser.add_argument("--signed", default="signed")
    parser.add_argument("--api", type=int, required=True)
    parser.add_argument("--timeout-seconds", type=int, default=3600)
    parser.add_argument("--code8-gates", action="store_true", help="strict local v0.3.2 to v0.3.4 acceptance")
    args = parser.parse_args()
    def expired(signum, frame):
        raise ops.ReleaseError("RELEASE_DEVICE_TIMEOUT")
    signal.signal(signal.SIGALRM, expired)
    signal.alarm(args.timeout_seconds)
    RESULTS.mkdir(parents=True, exist_ok=True)
    # Never mix interrupted runs or overwrite their evidence.
    if args.code8_gates:
        ops.require(not (RESULTS / "acceptance.json").exists(), "RELEASE_CODE8_STALE_ACCEPTANCE")
        with (RESULTS / "code8-phases.jsonl").open("x", encoding="ascii"):
            pass
    verify_release_target(args.api)
    global original_ime
    original_ime = shell("settings", "get", "secure", "default_input_method")
    ops.require(original_ime and original_ime != "null" and not original_ime.startswith(PACKAGE + "/"),
                "RELEASE_TEST_INITIAL_IME")
    try:
        ops.require(int(shell("getprop", "ro.build.version.sdk")) == args.api, "RELEASE_TEST_API")
        root()
        prepared, signed = Path(args.prepared), Path(args.signed)
        record = json.loads((signed / "release-provenance.json").read_text())
        apk = signed / ("miancak-" + record["version"] + ".apk")
        ops.verify_signed(apk)
        ops.require(ops.file_sha(apk) == record["apk_sha256"], "RELEASE_TEST_APK_DIGEST")
        previous = prepared / "previous.apk"
        baseline = previous if previous.is_file() else apk
        ops.verify_signed(baseline, previous=previous.is_file())
        old = ops.inspect_apk(baseline)
        new = ops.inspect_apk(apk)
        has_previous = previous.is_file()
        if has_previous:
            ops.require(old["version_code"] < new["version_code"], "RELEASE_UPGRADE_VERSION")
        baseline_split = split_resources(baseline)
        candidate_split = split_resources(apk)
        legacy_to_wanxiang = (has_previous and old["version"] == "0.3.2"
                             and old["version_code"] == 5 and not baseline_split and candidate_split)
        code8 = args.code8_gates
        candidate_hash = record["apk_sha256"]
        if code8:
            ops.require(legacy_to_wanxiang and new["version"] == "0.3.4" and new["version_code"] == 8
                        and ops.file_sha(baseline) == STABLE_CODE5_SHA256, "RELEASE_CODE8_EXACT_APK_PAIR")
        with code8_stage("baseline-install", code8, identity=STABLE_CODE5_SHA256):
            adb("install", "--no-incremental", str(prepared / "app-debug.apk"), timeout=180)
            adb("install", "--no-incremental", str(prepared / "app-debug-androidTest.apk"), timeout=180)
            adb("install", "--no-incremental", str(baseline), timeout=180)
            if code8:
                verified_installed_apk(STABLE_CODE5_SHA256)
            shell("svc", "wifi", "disable"); shell("svc", "data", "disable")
            shell("settings", "put", "secure", "show_ime_with_hard_keyboard", "1")
        with code8_stage("baseline-typing-and-data", code8, identity=STABLE_CODE5_SHA256):
            phase("prepare", setup_resources=baseline_split, code8=code8)
            inactive()
            before = snapshot("before-install")
            legacy_reference = legacy_rime_snapshot(before) if legacy_to_wanxiang else None
            if legacy_reference is not None:
                ops.require(any(record["bytes"] > 0 for record in legacy_reference.values()),
                            "RELEASE_LEGACY_RIME_NOT_PERSISTED")
        with code8_stage("signed-in-place-upgrade", code8, identity=candidate_hash):
            adb("install", "--no-incremental", "-r", str(apk), timeout=180)
            if code8:
                verified_installed_apk(candidate_hash)
            after = snapshot("after-install")
            ops.require(before == after, "RELEASE_UPGRADE_DATA_CHANGED")
        if code8:
            with code8_stage("public-wanxiang-download", True, identity=candidate_hash):
                phase("public-setup", setup_resources=True, fresh_download=True, code8=True)
        with code8_stage("candidate-offline-typing", code8, identity=candidate_hash):
            phase("verify", setup_resources=candidate_split and not code8, code8=code8)
            inactive()
        if code8:
            with code8_stage("explicit-private-input", True, identity=candidate_hash):
                initial = learning_store()
                phase("private-input", code8=True)
                inactive()
                ops.require(learning_store() == initial, "RELEASE_CODE8_PRIVATE_INPUT_WROTE_LEARNING")
            with code8_stage("ordinary-input-learning-control", True, identity=candidate_hash):
                phase("ordinary-input", code8=True)
                inactive()
                ops.require(learning_payload(learning_store()) != learning_payload(initial),
                            "RELEASE_CODE8_ORDINARY_INPUT_NO_LEARNING")
            with code8_stage("signed-shift-and-expanded-candidate-ui", True, identity=candidate_hash):
                phase("input-ui", code8=True)
                inactive()
            with code8_stage("custom-yaml-import-and-typing", True, identity=candidate_hash):
                seed_custom_yaml()
                phase("yaml-import", custom_yaml=True, code8=True)
                inactive()
                selected = custom_slot()
        with code8_stage("reboot-and-data", code8, identity=candidate_hash):
            before_boot = snapshot("before-reboot")
            if legacy_reference is not None:
                require_legacy_rime_preserved(legacy_reference, before_boot)
            boot_before = shell("cat", "/proc/sys/kernel/random/boot_id")
            adb("reboot")
            adb("wait-for-device", timeout=120)
            deadline = time.monotonic() + 150
            while time.monotonic() < deadline:
                if shell("getprop", "sys.boot_completed", check=False) == "1":
                    break
                time.sleep(2)
            else:
                raise ops.ReleaseError("RELEASE_REBOOT_TIMEOUT")
            root()
            boot_after = shell("cat", "/proc/sys/kernel/random/boot_id")
            ops.require(boot_after != boot_before, "RELEASE_REBOOT_NOT_REAL")
            if code8:
                shell("input", "keyevent", "82")
                unlock_deadline = time.monotonic() + 45
                while time.monotonic() < unlock_deadline:
                    state = subprocess.run(["adb", "shell", "-T", "am get-started-user-state 0"],
                                           timeout=5, capture_output=True)
                    if state.returncode == 0 and state.stdout.strip() == b"RUNNING_UNLOCKED" and not state.stderr:
                        break
                    time.sleep(1)
                else:
                    raise ops.ReleaseError("RELEASE_CODE8_USER_LOCKED")
                verified_installed_apk(candidate_hash)
                ops.require(custom_slot() == selected, "RELEASE_CODE8_CUSTOM_SELECTION_AFTER_REBOOT")
            after_boot = snapshot("after-reboot")
            if legacy_reference is not None:
                require_legacy_rime_preserved(legacy_reference, after_boot, after_reboot=True)
            ops.require(after_boot == before_boot, "RELEASE_REBOOT_DATA_CHANGED")
            if not code8:
                shell("input", "keyevent", "82")
        with code8_stage("offline-input-after-reboot", code8, identity=candidate_hash):
            phase("rebooted", code8=code8)
        if code8:
            with code8_stage("custom-yaml-typing-after-reboot", True, identity=candidate_hash):
                phase("yaml-rebooted", code8=True)
        ops.write_json(RESULTS / "acceptance.json", {
            "api": args.api, "source_sha": record["source_sha"], "apk_sha256": record["apk_sha256"],
            "certificate_sha256": ops.CERTIFICATE,
            "baseline_version_code": old["version_code"], "version_code": new["version_code"],
            "scenario": "previous-formal-release-upgrade" if has_previous else "bootstrap-same-version-reinstall",
            "input": "actual offline Chinese candidate commit and English typing",
            "data": "nonempty real userdb and preferences unchanged across install and reboot",
            "explicit_preferences": "Light theme and disabled Sup preserved",
            "real_reboot": True, "result": "passed",
            **({
                "baseline_apk_sha256": STABLE_CODE5_SHA256,
                "driver_apk_sha256": ops.file_sha(prepared / "app-debug.apk"),
                "instrumentation_apk_sha256": ops.file_sha(prepared / "app-debug-androidTest.apk"),
                "public_wanxiang_download": True,
                "shift_unselected_and_partial_and_expanded_tap": True,
                "custom_yaml_activated_and_used_after_reboot": True,
                "explicit_private_learning_unchanged_with_positive_control": True,
                "installed_signed_apk_hash_confirmed_after_upgrade_and_reboot": True,
                "phase_log_sha256": ops.file_sha(RESULTS / "code8-phases.jsonl"),
            } if code8 else {}),
        })
        print("PASS: SIGNED_APK_INSTALL_INPUT_UPGRADE_DATA_AND_REBOOT", flush=True)
    except Exception as failure:
        try:
            collect_failure_diagnostics(args.api, failure)
        except BaseException as diagnostic_error:
            # Even an alarm during collection must not replace the failed gate.
            print("Release failure diagnostics unavailable: " + type(diagnostic_error).__name__, file=sys.stderr)
        raise
    finally:
        failed = sys.exc_info()[0] is not None
        try:
            adb("pull", "/sdcard/Android/data/" + PACKAGE + ".debug/files/release-results",
                str(RESULTS / "device"), timeout=90, check=False)
        except BaseException as transfer_error:
            if not failed:
                raise
            print("Release UI evidence transfer unavailable: " + type(transfer_error).__name__, file=sys.stderr)
        finally:
            signal.alarm(0)

if __name__ == "__main__":
    sys.path.insert(0,str(Path(__file__).resolve().parents[2] / "scripts"))
    from run_with_timeout import guard_script
    guard_script(__file__)
    try:
        main()
    except ops.ReleaseError as failure:
        print("FAIL: " + str(failure), file=sys.stderr)
        raise SystemExit(1)
