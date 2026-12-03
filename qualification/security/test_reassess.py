# SPDX-License-Identifier: Apache-2.0
"""Offline regression controls for the retained-inventory reassessment contract."""
from datetime import datetime, timedelta, timezone
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from zipfile import ZipFile

from inventory import EMBEDDED_BOM, sha, write_json

PURL = "pkg:maven/example/shared@1"


class ReassessmentTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.subject = self.root / "subject"
        self.subject.mkdir()
        self.output = self.root / "result"
        self.publisher = self.root / "publisher.json"
        write_json(self.publisher, [])
        self.cache = self.root / "cache"
        self.db = self.cache / "db"
        self.db.mkdir(parents=True)
        now = datetime.now(timezone.utc)
        self.feed = {
            "Version": 2, "UpdatedAt": (now - timedelta(hours=1)).isoformat(),
            "NextUpdate": (now + timedelta(hours=1)).isoformat(),
        }
        write_json(self.db / "metadata.json", self.feed)
        (self.db / "trivy.db").write_bytes(b"fixture database")
        self.inventory = self.subject / "inventory.cdx.json"
        self.artifact = self.subject / "artifact.zip"
        bom = {
            "bomFormat": "CycloneDX", "specVersion": "1.7", "version": 1,
            "metadata": {"component": {"bom-ref": "root", "type": "application", "name": "example"}},
            "components": [
                {"bom-ref": ref, "type": "library", "name": "shared", "purl": PURL, "isExternal": provided}
                for ref, provided in [("local-jar", False), ("provided-jar", True)]
            ],
        }
        write_json(self.inventory, bom)
        with ZipFile(self.artifact, "w") as archive:
            archive.write(self.inventory, EMBEDDED_BOM)
        self.binding = {
            "kind": "package", "sourceRevision": "a" * 40,
            "companionSource": {"revision": "b" * 40, "association": "asserted"},
            "artifact": {"sha256": sha(self.artifact)}, "inventory": {"sha256": sha(self.inventory)},
        }
        self.binding_path = self.subject / "binding.json"
        write_json(self.binding_path, self.binding)
        self.scan_result = self.root / "scanner-result.json"
        self.vulnerabilities = []
        self.bin_dir = self.root / "bin"
        self.bin_dir.mkdir()
        scanner = self.bin_dir / "trivy"
        scanner.write_text(
            "#!/bin/sh\n"
            'if [ "$1" = --version ]; then echo fixture-trivy; exit 0; fi\n'
            'if [ "$FAKE_SCANNER" = failure ]; then echo fixture-error >&2; exit 8; fi\n'
            'cat "$FAKE_SCANNER"\n',
            encoding="utf-8",
        )
        scanner.chmod(0o700)

    def assess(self, *, recognized=(PURL,), scanner_fails=False, expect_code=0):
        packages = [{"Identifier": {"PURL": purl}} for purl in recognized]
        write_json(self.scan_result, {"Results": [{"Packages": packages, "Vulnerabilities": self.vulnerabilities}]})
        tool = Path(__file__).with_name("reassess.py")
        args = [
            sys.executable, str(tool), str(self.output), str(self.subject), "--cached",
            "--cache", str(self.cache), "--publisher-evidence", str(self.publisher),
        ]
        env = {
            **os.environ, "PATH": f"{self.bin_dir}{os.pathsep}{os.environ['PATH']}",
            "FAKE_SCANNER": "failure" if scanner_fails else str(self.scan_result),
        }
        result = subprocess.run(args, env=env, capture_output=True, text=True, timeout=10)
        self.assertEqual(result.returncode, expect_code, result.stdout + result.stderr)
        if expect_code == 2:
            self.assertFalse((self.output / "summary.json").exists())
            return result.stderr
        return json.loads((self.output / "summary.json").read_bytes())

    def assert_rejected_before_scan(self, message):
        summary = self.assess(expect_code=1)
        self.assertEqual(summary["status"], "incomplete")
        self.assertIn(message, summary["error"])
        self.assertFalse(list(self.output.glob("subject-*.trivy.json")))

    def test_artifact_digest(self):
        self.artifact.write_bytes(b"changed")
        self.assert_rejected_before_scan("Artifact digest mismatch")

    def test_inventory_digest(self):
        self.inventory.write_bytes(b"changed")
        self.assert_rejected_before_scan("Inventory digest mismatch")

    def test_stale_feed(self):
        self.feed["UpdatedAt"] = "2020-01-01T00:00:00Z"
        write_json(self.db / "metadata.json", self.feed)
        self.assert_rejected_before_scan("Stale or invalid")

    def test_invalid_feed_metadata(self):
        self.feed["NextUpdate"] = "invalid"
        write_json(self.db / "metadata.json", self.feed)
        self.assert_rejected_before_scan("Invalid isoformat")

    def test_empty_recognition(self):
        result = self.assess(recognized=(), expect_code=1)
        self.assertEqual(result["status"], "incomplete")
        self.assertEqual(result["subjects"][0]["missingRecognition"], [PURL])

    def test_scanner_execution_fails(self):
        result = self.assess(scanner_fails=True, expect_code=1)
        self.assertEqual(result["status"], "incomplete")
        self.assertIn("exit status 8", result["subjects"][0]["error"])
        self.assertIn("fixture-error", (self.output / "subject-1.trivy.log").read_text())

    def test_companion_is_an_assertion(self):
        result = self.assess()
        self.assertEqual(result["status"], "no-advisory-matches")
        self.assertEqual(result["subjects"][0]["binding"]["companionSource"]["association"], "asserted")

    def test_cannot_claim_verified_companion_by_editing_binding(self):
        self.binding["companionSource"]["association"] = "verified"
        write_json(self.binding_path, self.binding)
        self.assert_rejected_before_scan("explicitly asserted")

    def test_matches_are_advisory_and_aliases_preserve_occurrences(self):
        self.vulnerabilities = [{
            "VulnerabilityID": "CVE-fixture", "Severity": "HIGH",
            "PkgIdentifier": {"PURL": PURL}, "FixedVersion": "2",
        }]
        write_json(self.publisher, [
            {"purl": PURL, "aliases": ["GHSA-fixture", "CVE-fixture"], "severity": "high", "source": "https://example.test/a"},
            {"purl": PURL, "aliases": ["CVE-publisher-only"], "severity": "critical", "source": "https://example.test/b"},
        ])
        result = self.assess()
        self.assertEqual(result["status"], "matches-requiring-triage")
        findings = result["subjects"][0]["findings"]
        merged = [item for item in findings if "CVE-fixture" in item["aliases"]]
        self.assertEqual({(item["bomRef"], item["role"]) for item in merged},
                         {("local-jar", "bundled"), ("provided-jar", "external-provider")})
        self.assertTrue(all(item["aliases"] == ["CVE-fixture", "GHSA-fixture"] for item in merged))
        self.assertTrue(all({row["origin"] for row in item["evidence"]} == {"trivy", "publisher"} for item in merged))
        self.assertEqual(sum(item["aliases"] == ["CVE-publisher-only"] for item in findings), 2)
        self.assertEqual(sha(self.publisher), sha(self.output / "publisher-evidence.json"))

    def test_standard_inventory_keeps_platforms_and_matches_gradle_project_qualifiers(self):
        bom = json.loads(self.inventory.read_text())
        platform = "pkg:maven/example/version-bom@1?type=pom"
        bom["components"] = [
            {"bom-ref": "project", "type": "library", "name": "shared", "purl": PURL + "?project_path=%3Ashared"},
            {"bom-ref": "constraints", "type": "library", "name": "version-bom", "purl": platform},
        ]
        write_json(self.inventory, bom)
        jar = self.subject / "artifact.jar"
        jar.write_bytes(b"synthetic finished JAR bytes")
        self.binding.update(kind="shaded", artifact={"sha256": sha(jar)}, inventory={"sha256": sha(self.inventory)})
        write_json(self.binding_path, self.binding)
        result = self.assess(recognized=(PURL + "?project_path=:shared",))
        self.assertEqual(result["status"], "no-advisory-matches")
        constraints = [row for row in result["subjects"][0]["outsideRequiredRecognition"]
                       if row["role"] == "platform-constraint"]
        self.assertEqual([row["inventoryPurl"] for row in constraints], [platform])

    def test_unavailable_output_is_execution_failure_without_report(self):
        self.output.mkdir()
        self.assertIn("Execution failed without a complete report", self.assess(expect_code=2))


if __name__ == "__main__":
    unittest.main()
