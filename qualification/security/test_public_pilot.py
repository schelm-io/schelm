# SPDX-License-Identifier: Apache-2.0
"""Focused checks of the public C2 boundary, with no network or scanner."""
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
from zipfile import ZipFile

import public_pilot as pilot


class PublicPilotTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)

    def test_artifact_origin(self):
        run = {
            "event": "workflow_dispatch", "head_branch": "main", "path": pilot.WORKFLOW,
            "head_repository": {"full_name": "schelm-io/schelm"}, "status": "completed",
        }
        self.assertTrue(pilot.trusted_run(run))
        for override in (
            {"event": "pull_request"}, {"head_branch": "other"}, {"path": "different.yml"},
            {"head_repository": {"full_name": "someone/schelm"}}, {"status": "in_progress"},
        ):
            with self.subTest(override=override):
                self.assertFalse(pilot.trusted_run({**run, **override}))

    def test_exact_members_and_digest(self):
        archive = self.root / "source.zip"
        with ZipFile(archive, "w") as bundle:
            for name in pilot.SUBJECT_FILES:
                bundle.writestr(name, name)
        dest = self.root / "subject"
        receipt = {"id": 17, "digest": "sha256:" + pilot.sha(archive), "expired": False, "size_in_bytes": 100}

        def download(endpoint, output):
            self.assertEqual(endpoint, "actions/artifacts/17/zip")
            output.write_bytes(archive.read_bytes())

        with patch.object(pilot, "github", side_effect=download):
            pilot.retrieve(receipt, dest, pilot.SUBJECT_FILES)
            with self.assertRaisesRegex(ValueError, "digest mismatch"):
                pilot.retrieve({**receipt, "digest": "sha256:" + "0" * 64}, self.root / "wrong", pilot.SUBJECT_FILES)
        self.assertEqual({path.name for path in dest.iterdir()}, set(pilot.SUBJECT_FILES))
        with ZipFile(archive, "a") as bundle:
            bundle.writestr("../extra", "ignored")
        with self.assertRaisesRegex(ValueError, "Unexpected archive contents"):
            pilot.unpack(archive, self.root / "unsafe", pilot.SUBJECT_FILES)

    def test_projection_and_material_changes(self):
        row = {
            "bomRef": "ref", "role": "external-provider", "purl": "pkg:maven/example/component@1",
            "aliases": ["CVE-example", "GHSA-example"],
            "evidence": [{"origin": "trivy", "severity": "LOW", "fixedVersion": "2", "internal": "private"}],
        }
        raw = {
            "status": "matches-requiring-triage", "error": "/private/local", "publisherInput": "private",
            "subjects": [{"input": "/private/local", "findings": [row]}],
        }
        public = pilot.public_result(raw)
        self.assertNotIn("private", json.dumps(public))
        self.assertEqual(public["findings"][0]["role"], "external-provider")
        prior = {"findings": [{**public["findings"][0], "aliases": list(reversed(row["aliases"]))}]}
        self.assertEqual(pilot.material(public), pilot.material(prior))
        prior["findings"][0]["role"] = "bundled"
        self.assertNotEqual(pilot.material(public), pilot.material(prior))
        self.assertNotEqual(pilot.material(public), pilot.material({"findings": []}))

    def test_previous_complete_uses_older_trusted_successful_binding(self):
        binding = {"sourceRevision": "candidate"}
        entries = [
            {"id": 41, "name": pilot.COMPLETE_NAME, "expired": False, "workflow_run": {"id": 40}},
            {"id": 31, "name": pilot.COMPLETE_NAME, "expired": False, "workflow_run": {"id": 30}},
            {"id": 21, "name": pilot.COMPLETE_NAME, "expired": False, "workflow_run": {"id": 20}},
        ]
        run = {
            "event": "workflow_dispatch", "head_branch": "main", "path": pilot.WORKFLOW,
            "head_repository": {"full_name": "schelm-io/schelm"}, "status": "completed", "conclusion": "success",
        }
        report = {"mode": "product", "status": "matches-requiring-triage", "binding": binding}

        def write_previous(metadata, destination, names):
            self.assertEqual(metadata["id"], 21)
            self.assertIn("report.json", names)
            destination.mkdir()
            (destination / "report.json").write_text(json.dumps(report))

        responses = [{"artifacts": entries}, {**run, "event": "pull_request"}, {**run, "conclusion": "failure"}, run]
        with patch.object(pilot, "github", side_effect=responses):
            with patch.object(pilot, "retrieve", side_effect=write_previous):
                self.assertEqual(pilot.previous_complete(self.root, binding), (report, 20))

    def test_failed_notifier_does_not_suppress_unchanged_findings(self):
        binding = {"sourceRevision": "candidate"}
        entries = [{"id": 21, "name": pilot.COMPLETE_NAME, "expired": False, "workflow_run": {"id": 20}}]
        run = {
            "event": "workflow_dispatch", "head_branch": "main", "path": pilot.WORKFLOW,
            "head_repository": {"full_name": "schelm-io/schelm"}, "status": "completed", "conclusion": "failure",
        }
        with patch.object(pilot, "github", side_effect=[{"artifacts": entries}, run]):
            with patch.object(pilot, "retrieve") as retrieve:
                self.assertEqual(pilot.previous_complete(self.root, binding), (None, None))
                retrieve.assert_not_called()

    def test_failure_does_not_replace_complete_report(self):
        for mode, failure in (("failure-control", "no-report-control"), ("product", "input-retrieval")):
            with self.subTest(mode=mode), patch.dict("os.environ", {"GITHUB_OUTPUT": str(self.root / mode)}):
                work = self.root / f"{mode}-work"
                pilot.assess(mode, work, "")
                report = json.loads((work / "public" / "report.json").read_bytes())
                self.assertEqual(report["status"], "execution-failure")
                self.assertEqual(report["failure"], failure)
                self.assertNotIn("binding", report)
                self.assertIn("notify=true", (self.root / mode).read_text())
                self.assertEqual([path.name for path in (work / "public").iterdir()], ["report.json"])


if __name__ == "__main__":
    unittest.main()
