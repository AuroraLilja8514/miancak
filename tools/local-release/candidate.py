#!/usr/bin/env python3
"""Protected signing handoff only. No Android acceptance or GitHub publishing."""
from __future__ import annotations

import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import textwrap
import zipfile

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "tools/protected-preview"))
import release_ops as ops
from install_handoff_tools import install
from run_with_timeout import guard_script
from sign_apk import sign

WORKFLOW = "AuroraLilja8514/miancak/.github/workflows/local-release-sign.yml@refs/heads/master"
SIGNED = "miancak-0.3.4.apk"
INPUTS = ("unsigned.apk", "app-debug.apk", "app-debug-androidTest.apk")
FORMAL = "74e884ef6465c96b57daa174ae5f5ce585f2c55417b591c76b8b77f212684bd5"
VERSION = "0.3.4"
CODE = 8
REQUEST_PATH = r"\.github/release-requests/local-v0\.3\.4-code8-[a-z0-9]{8,32}\.json"


def env(name):
    return os.environ.get(name, "")


def checked_hex(value, count, code):
    ops.require(isinstance(value, str) and re.fullmatch(r"[0-9a-f]{%d}" % count, value), code)
    return value


def digest(value):
    return checked_hex(value.removeprefix("sha256:"), 64, "ARTIFACT_DIGEST")


def number(value):
    ops.require(re.fullmatch(r"[1-9][0-9]{0,19}", value), "RUN_OR_ARTIFACT_ID")
    return int(value)


def recipient(value):
    ops.require(isinstance(value, str) and re.fullmatch(r"age1[023456789acdefghjklmnpqrstuvwxyz]{58}", value), "AGE_RECIPIENT")
    return value


def git(*args):
    return ops.command(["git", "-C", ROOT, *args], timeout=20).stdout.decode("ascii").strip()


def push_request(revision):
    event = Path(env("GITHUB_EVENT_PATH"))
    ops.require(event.stat().st_size <= 1_000_000, "REQUEST_EVENT_SIZE")
    payload = json.loads(event.read_bytes())
    parent = checked_hex(payload.get("before"), 40, "REQUEST_PARENT")
    ops.require(payload.get("after") == revision and payload.get("ref") == "refs/heads/master"
                and payload.get("forced") is False and git("rev-list", "--parents", "-n", "1", revision)
                == f"{revision} {parent}", "REQUEST_PUSH_SHAPE")
    change = re.fullmatch(r"A\t(" + REQUEST_PATH + ")", git("diff", "--name-status", parent, revision))
    ops.require(change, "REQUEST_ONLY_NEW_FILE")
    path = change[1]
    ops.require(re.fullmatch(r"100644 blob [a-f0-9]{40}\t" + re.escape(path),
                             git("ls-tree", revision, "--", path)), "REQUEST_FILE_MODE")
    blob = revision + ":" + path
    ops.require(int(git("cat-file", "-s", blob)) <= 1024, "REQUEST_SIZE")
    record = json.loads(git("show", blob))
    ops.require(isinstance(record, dict) and set(record) == {"schema", "source", "recipient"}
                and record["schema"] == "miancak-local-release-sign-v1"
                and record["source"] == parent, "REQUEST_FIELDS")
    return parent, recipient(record["recipient"])


def context():
    revision = checked_hex(env("GITHUB_WORKFLOW_SHA"), 40, "WORKFLOW_SHA")
    event = env("GITHUB_EVENT_NAME")
    ops.require(env("GITHUB_REPOSITORY") == ops.REPO and env("GITHUB_REPOSITORY_ID") == str(ops.REPO_ID)
                and env("GITHUB_REF") == "refs/heads/master" and env("GITHUB_REF_PROTECTED") == "true"
                and event in ("workflow_dispatch", "push") and env("GITHUB_RUN_ATTEMPT") == "1"
                and env("GITHUB_ACTOR_ID") == "315702774" and env("GITHUB_ACTOR") == "AuroraLilja8514"
                and env("GITHUB_WORKFLOW_REF") == WORKFLOW
                and env("GITHUB_SHA") == revision == git("rev-parse", "HEAD"),
                "UNTRUSTED_WORKFLOW_CONTEXT")
    if event == "push":
        source, address = push_request(revision)
    else:
        source, address = env("LOCAL_RELEASE_SOURCE"), recipient(env("LOCAL_RELEASE_RECIPIENT"))
        ops.require(source == revision, "SOURCE_SHA")
    return {"source": source, "workflow_revision": revision,
            "tree": checked_hex(git("rev-parse", source + "^{tree}"), 40, "SOURCE_TREE"),
            "run_id": number(env("GITHUB_RUN_ID")), "attempt": 1, "recipient": address}


def guard(identity):
    branch = ops.api("git/ref/heads/master")
    ops.require(branch["object"]["sha"] == identity["workflow_revision"], "MASTER_MOVED")
    stable = ops.api("releases/latest")
    ops.require(stable.get("tag_name") == "v0.3.2" and not stable.get("draft")
                and not stable.get("prerelease")
                and any(item.get("name") == "miancak-0.3.2.apk" and item.get("digest") == "sha256:" + FORMAL
                        for item in stable["assets"]),
                "EXPECTED_PUBLIC_BASELINE")


def stage_dir():
    return Path(os.environ["RUNNER_TEMP"]) / "miancak-local-test"


def inspect_candidate(apk):
    actual = ops.inspect_apk(apk)
    ops.validate_apk(actual)
    ops.require(actual["version"] == VERSION and actual["version_code"] == CODE, "CANDIDATE_VERSION")
    with zipfile.ZipFile(apk) as contents:
        ops.require("assets/rime/delivery.json" in contents.namelist(), "CANDIDATE_NOT_SPLIT")
    root, _ = ops.sdk_tools()
    probe = ops.command([root / "apksigner", "verify", apk],
                        env=ops.java_environment(), allow_failure=True)
    ops.require(probe.returncode != 0, "CANDIDATE_EXPECTED_UNSIGNED")
    return actual


def stage(identity, folder):
    folder.mkdir(parents=True, mode=0o700)
    for name, location in zip(INPUTS, ("release", "debug", "androidTest/debug"), strict=True):
        sources = list((ROOT / "build/outputs/apk" / location).glob("*.apk"))
        ops.require(len(sources) == 1, "BUILD_OUTPUT_COUNT")
        shutil.copyfile(sources[0], folder / name)
    inspect_candidate(folder / "unsigned.apk")
    ops.write_json(folder / "build.json", {**identity, "files": {n: ops.file_sha(folder/n) for n in INPUTS}})


def producer_identity(item, ident, artifact_id, sha):
    run = item.get("workflow_run")
    ops.require(item.get("id") == artifact_id and item.get("expired") is False
                and item.get("name") == f"local-release-input-{ident['run_id']}-{ident['attempt']}"
                and item.get("digest") == "sha256:" + sha
                and isinstance(run, dict) and run.get("id") == ident["run_id"]
                and run.get("head_sha") == ident["workflow_revision"], "PRODUCER_ARTIFACT")


def authenticated_inputs(folder, identity):
    artifact_id = number(env("INPUT_ID"))
    sha = digest(env("INPUT_DIGEST"))
    artifact = ops.api("actions/artifacts/" + str(artifact_id))
    producer_identity(artifact, identity, artifact_id, sha)
    zipped = folder.parent / "input.zip"
    ops.download_api("actions/artifacts/" + str(artifact_id) + "/zip", zipped, sha)
    folder.mkdir(mode=0o700)
    with ops.checked_archive(zipped) as z:
        expected = set(INPUTS) | {"build.json"}
        ops.require(len(z.infolist()) == len(expected) and set(z.namelist()) == expected,
                    "INPUT_FILE_SET")
        for item in z.infolist():
            limit = 4096 if item.filename == "build.json" else 96 * 1024 * 1024
            ops.require(not item.is_dir() and 0 < item.file_size <= limit, "INPUT_FILE_SIZE")
            with z.open(item) as src, (folder / item.filename).open("xb") as dst:
                shutil.copyfileobj(src, dst)
    zipped.unlink()
    check_inputs(folder, identity)
    return artifact_id, sha


def check_inputs(folder, identity):
    measured = {n: ops.file_sha(folder/n) for n in INPUTS}
    ops.require(json.loads((folder / "build.json").read_text()) == {**identity, "files": measured},
                "PRODUCER_DIGEST")
    return measured


def receive(identity, stage_):
    guard(identity)
    stage_.mkdir(mode=0o700)
    folder = stage_ / "input"
    artifact_id, sha = authenticated_inputs(folder, identity)
    actual = inspect_candidate(folder / "unsigned.apk")
    _, sdk = ops.sdk_tools()
    tools = stage_ / "tools"
    tools.mkdir(mode=0o700)
    install(tools, "age")
    recipient_check = subprocess.run([tools / "age", "-r", identity["recipient"]],
                                     input=b"miancak recipient check", capture_output=True,
                                     env={"PATH": "/usr/bin:/bin", "LANG": "C"}, timeout=10)
    ops.require(recipient_check.returncode == 0 and recipient_check.stdout.startswith(b"age-encryption.org/v1"),
                "AGE_RECIPIENT_CHECKSUM")
    signing_workflow = (ROOT / ".github/workflows/signing-credentials.yml").read_text()
    java = re.search(r"^          // MIANCAK_CREDENTIAL_PROBE_BEGIN\n(.*?)"
                     r"^          // MIANCAK_CREDENTIAL_PROBE_END$", signing_workflow, re.M | re.S)
    ops.require(java, "CREDENTIAL_PROBE_SOURCE")
    probe = tools / "MiancakCredentialProbe.java"
    probe.write_text(textwrap.dedent(java[1]))
    ops.command([Path(env("JAVA_HOME_17_X64")) / "bin/javac", "-encoding", "UTF-8", "-d", tools, probe])
    record = {
        **actual, "format_version": 1, "repository": ops.REPO,
        "certificate_sha256": ops.CERTIFICATE, "source_sha": identity["source"],
        "application_tree_sha256": identity["tree"], "ci_run_id": identity["run_id"],
        "ci_artifact_id": artifact_id, "ci_artifact_digest": sha,
        "build_tools_version": ops.BUILD_TOOLS, "tool_sha256": sdk,
        "unsigned_apk_sha256": ops.file_sha(folder / "unsigned.apk"),
        "previous_release": {"tag": "v0.3.2", "apk_sha256": FORMAL},
    }
    ops.write_json(folder / "prepared.json", record)
    (folder / "release-notes.md").write_text("用于 Android 15 本地验收，尚未发布。\n")


def seal(identity, stage_):
    folder = stage_ / "input"
    measured = check_inputs(folder, identity)
    tools, output = stage_ / "tools", stage_ / "signed"
    try:
        result = sign(folder, output, tools)
        # Do not pass a secret-bearing environment to the encryption subprocess.
        with zipfile.ZipFile(stage_ / "candidate.zip", "x") as z:
            for name in (SIGNED, "release-provenance.json", "SHA256SUMS.txt"):
                z.write(output / name, name)
        process = subprocess.run(
            [tools / "age", "-r", identity["recipient"], "-o", stage_ / "candidate.age", stage_ / "candidate.zip"],
            env={"PATH": "/usr/bin:/bin", "LANG": "C"}, capture_output=True, timeout=60)
        ops.require(process.returncode == 0 and (stage_ / "candidate.age").stat().st_size > 0, "CANDIDATE_ENCRYPT")
        ops.write_json(stage_ / "sealed.json", {**identity, "unsigned_artifact_id": result["ci_artifact_id"],
                       "unsigned_artifact_sha256": result["ci_artifact_digest"], "inputs": measured,
                       "ciphertext_sha256": ops.file_sha(stage_ / "candidate.age"),
                       "apk_sha256": result["apk_sha256"], "certificate_sha256": ops.CERTIFICATE,
                       "version_code": CODE, "android_acceptance": "not-run"})
    finally:
        (stage_ / "candidate.zip").unlink(missing_ok=True)
        if output.exists():
            shutil.rmtree(output)


def attest(identity, stage_):
    record = json.loads((stage_ / "sealed.json").read_text())
    ops.require(not (stage_ / "signed").exists() and not (stage_ / "candidate.zip").exists()
                and ops.file_sha(stage_ / "candidate.age") == record.get("ciphertext_sha256"),
                "SEALED_CIPHERTEXT")
    ops.require(all(record.get(k) == v for k, v in identity.items())
                and record.get("android_acceptance") == "not-run", "SEALED_IDENTITY")
    sha = digest(env("SEALED_DIGEST"))
    ops.write_json(stage_ / "predicate.json", {**record, "artifact_id": number(env("SEALED_ID")),
                   "artifact_sha256": sha})
    with open(os.environ["GITHUB_OUTPUT"], "a") as stream:
        stream.write(f"digest=sha256:{sha}\n")


def main():
    import argparse
    p = argparse.ArgumentParser()
    p.add_argument("action", choices=("guard", "stage", "receive", "seal", "attest"))
    action = p.parse_args().action
    try:
        identity = context()
        directory = stage_dir()
        if action == "guard":
            guard(identity)
        elif action == "stage":
            stage(identity, directory / "input")
        else:
            {"receive": receive, "seal": seal, "attest": attest}[action](identity, directory)
    except Exception:
        # A credential-bearing failure must never relay exception arguments.
        raise SystemExit("FAIL: LOCAL_RELEASE_" + action.upper()) from None
    if action == "seal":
        print("PASS: ENCRYPTED_SIGNED_CANDIDATE; ANDROID ACCEPTANCE NOT RUN", flush=True)


if __name__ == "__main__":
    guard_script(__file__)
    main()
