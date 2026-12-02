import json
import os
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest.mock import patch
import zipfile

import candidate as c

SOURCE = "a" * 40
TREE = "b" * 40
ARTIFACT = "c" * 64
RECIPIENT = "age1" + "q" * 58
IDENTITY = {"source": SOURCE, "workflow_revision": SOURCE, "tree": TREE, "run_id": 201, "attempt": 1, "recipient": RECIPIENT}
ENV = {
    "LOCAL_RELEASE_SOURCE": SOURCE, "LOCAL_RELEASE_RECIPIENT": RECIPIENT,
    "GITHUB_REPOSITORY": c.ops.REPO, "GITHUB_REPOSITORY_ID": str(c.ops.REPO_ID),
    "GITHUB_REF": "refs/heads/master", "GITHUB_REF_PROTECTED": "true",
    "GITHUB_EVENT_NAME": "workflow_dispatch", "GITHUB_RUN_ATTEMPT": "1",
    "GITHUB_ACTOR_ID": "315702774", "GITHUB_ACTOR": "AuroraLilja8514",
    "GITHUB_WORKFLOW_REF": c.WORKFLOW, "GITHUB_SHA": SOURCE,
    "GITHUB_WORKFLOW_SHA": SOURCE, "GITHUB_RUN_ID": "201",
}


class LocalSigningTest(unittest.TestCase):
    def test_owner_protected_dispatch_is_required(self):
        def git(*args):
            return TREE if args[-1] == SOURCE + "^{tree}" else SOURCE
        with patch.object(c, "git", side_effect=git), patch.dict(os.environ, ENV, clear=True):
            self.assertEqual(c.context(), IDENTITY)
            for field in ENV:
                with self.subTest(field=field), patch.dict(os.environ, {field: "invalid"}):
                    with self.assertRaises(c.ops.ReleaseError):
                        c.context()

    def test_push_requires_single_added_request_against_exact_parent(self):
        parent, revision = "9" * 40, SOURCE
        path = ".github/release-requests/local-v0.3.4-code8-a1234567.json"
        request = {"schema": "miancak-local-release-sign-v1", "source": parent, "recipient": RECIPIENT}
        payload = {"before": parent, "after": revision, "ref": "refs/heads/master", "forced": False}
        with tempfile.TemporaryDirectory() as tmp:
            event = Path(tmp) / "event"
            event.write_text(json.dumps(payload))
            output = [f"{revision} {parent}", f"A\t{path}", f"100644 blob {TREE}\t{path}",
                      "180", json.dumps(request)]
            with patch.dict(os.environ, {"GITHUB_EVENT_PATH": str(event)}):
                with patch.object(c, "git", side_effect=output):
                    self.assertEqual(c.push_request(revision), (parent, RECIPIENT))
                for index, invalid in ((0, f"{revision} {parent} {TREE}"), (1, f"M\t{path}"),
                                       (1, f"A\t{path}\nM\tcode.java"), (2, f"120000 blob {TREE}\t{path}"),
                                       (3, "1025"), (4, json.dumps({**request, "source": TREE}))):
                    run = list(output)
                    run[index] = invalid
                    with self.subTest(index=index, invalid=invalid), patch.object(c, "git", side_effect=run):
                        with self.assertRaises(c.ops.ReleaseError):
                            c.push_request(revision)

    def test_refuses_master_movement_or_baseline_change(self):
        baseline = {"tag_name": "v0.3.2", "draft": False, "prerelease": False,
                    "assets": [{"name": "miancak-0.3.2.apk", "digest": "sha256:" + c.FORMAL}]}
        with patch.object(c.ops, "api", side_effect=[{"object": {"sha": SOURCE}}, baseline]):
            c.guard(IDENTITY)
        with patch.object(c.ops, "api", return_value={"object": {"sha": TREE}}):
            with self.assertRaisesRegex(c.ops.ReleaseError, "MASTER_MOVED"):
                c.guard(IDENTITY)
        with patch.object(c.ops, "api", side_effect=[{"object": {"sha": SOURCE}}, {**baseline, "assets": []}]):
            with self.assertRaisesRegex(c.ops.ReleaseError, "PUBLIC_BASELINE"):
                c.guard(IDENTITY)

    def test_artifact_must_match_exact_run_attempt_name_source_and_digest(self):
        item = {"id": 4, "expired": False, "name": "local-release-input-201-1",
                "digest": "sha256:" + ARTIFACT, "workflow_run": {"id": 201, "head_sha": SOURCE}}
        c.producer_identity(item, IDENTITY, 4, ARTIFACT)
        for k in item:
            with self.subTest(k=k), self.assertRaisesRegex(c.ops.ReleaseError, "PRODUCER_ARTIFACT"):
                c.producer_identity({**item, k: None}, IDENTITY, 4, ARTIFACT)

    def test_changed_input_never_calls_signer(self):
        with tempfile.TemporaryDirectory() as tmp:
            stage = Path(tmp)
            folder = stage / "input"
            folder.mkdir()
            for name in c.INPUTS:
                (folder / name).write_bytes(b"test")
            (folder / "build.json").write_text(json.dumps({**IDENTITY, "files": {n: c.ops.digest(b"test") for n in c.INPUTS}}))
            (folder / "unsigned.apk").write_bytes(b"other")
            with patch.object(c, "sign") as sign:
                with self.assertRaisesRegex(c.ops.ReleaseError, "PRODUCER_DIGEST"):
                    c.seal(IDENTITY, stage)
                sign.assert_not_called()
            self.assertFalse((stage / "candidate.age").exists())

    def test_success_clears_plaintext_and_binds_ciphertext_without_claiming_android(self):
        with tempfile.TemporaryDirectory() as tmp:
            stage = Path(tmp)
            def sign(folder, output, tools):
                output.mkdir()
                for n in (c.SIGNED, "release-provenance.json", "SHA256SUMS.txt"):
                    (output / n).write_bytes(b"dummy")
                return {"ci_artifact_id": 4, "ci_artifact_digest": ARTIFACT, "apk_sha256": "d" * 64}
            def encrypt(cmd, **kwargs):
                self.assertNotIn("MIANCAK_RELEASE_KEYSTORE_B64", kwargs["env"])
                with zipfile.ZipFile(cmd[-1]) as z:
                    self.assertEqual(set(z.namelist()), {c.SIGNED, "release-provenance.json", "SHA256SUMS.txt"})
                Path(cmd[-2]).write_bytes(b"ciphertext")
                return subprocess.CompletedProcess(cmd, 0)
            with patch.object(c, "check_inputs", return_value={"unsigned.apk": "e"*64}), \
                 patch.object(c, "sign", side_effect=sign), patch.object(c.subprocess, "run", side_effect=encrypt):
                c.seal(IDENTITY, stage)
            self.assertFalse((stage / "candidate.zip").exists())
            self.assertFalse((stage / "signed").exists())
            output = stage / "github_output"
            with patch.dict(os.environ, {"SEALED_ID": "100", "SEALED_DIGEST": ARTIFACT, "GITHUB_OUTPUT": str(output)}):
                c.attest(IDENTITY, stage)
                predicate = json.loads((stage / "predicate.json").read_text())
                self.assertEqual(predicate["artifact_id"], 100)
                self.assertEqual(predicate["artifact_sha256"], ARTIFACT)
                self.assertEqual(predicate["android_acceptance"], "not-run")
                self.assertEqual(predicate["ciphertext_sha256"], c.ops.digest(b"ciphertext"))
                (stage / "candidate.age").write_bytes(b"wrong")
                with self.assertRaisesRegex(c.ops.ReleaseError, "SEALED_CIPHERTEXT"):
                    c.attest(IDENTITY, stage)

    def test_encryption_failure_cleans_plaintext(self):
        with tempfile.TemporaryDirectory() as tmp:
            stage = Path(tmp)
            def sign(folder, output, tools):
                output.mkdir()
                for n in (c.SIGNED, "release-provenance.json", "SHA256SUMS.txt"):
                    (output / n).write_bytes(b"dummy")
            with patch.object(c, "check_inputs", return_value={}), patch.object(c, "sign", side_effect=sign), \
                    patch.object(c.subprocess, "run", return_value=subprocess.CompletedProcess([], 1)):
                with self.assertRaisesRegex(c.ops.ReleaseError, "CANDIDATE_ENCRYPT"):
                    c.seal(IDENTITY, stage)
            self.assertFalse((stage / "candidate.zip").exists())
            self.assertFalse((stage / "signed").exists())
            self.assertFalse((stage / "candidate.age").exists())


if __name__ == "__main__":
    c.guard_script(__file__)
    unittest.main()
