#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""Reassess retained ScHelm CycloneDX subjects with an isolated Trivy cache."""
import argparse
from collections import defaultdict
from datetime import datetime, timedelta, timezone
import json
import os
import re
from pathlib import Path
import shutil
import subprocess
import time
import sys
from urllib.parse import parse_qs, unquote, urlsplit
from zipfile import BadZipFile

from inventory import REVISION, package_bom, require, sha, write_json

EVIDENCE_ERRORS = (ValueError, KeyError, TypeError, AttributeError, OSError, BadZipFile, subprocess.SubprocessError)
LIMITS = [
    "Assessment covers recognized Maven coordinates and any supplied publisher triage.",
    "First-party code, upstream-shaded components, non-Maven requirements, the host JDK/Gradle and build/CI exposures are outside this scope.",
    "External provider matches describe declared selections. Deployment applicability requires the actual host's loaded versions and class sources.",
    "Advisories can be missing from the feed. Keep relevant unresolved publisher findings in the private triage input.",
]


def purl_key(purl):
    # Trivy decodes the Gradle-specific project path qualifier. Match the same
    # identity while keeping each original CycloneDX occurrence and PURL.
    return re.sub(r"([?&]project_path=)([^&#]+)", lambda match: match[1] + unquote(match[2]), purl)


def occurrences(subject):
    binding = json.loads((subject / "binding.json").read_bytes())
    require(REVISION.fullmatch(binding["sourceRevision"]), "Invalid producing revision")
    companion = binding["companionSource"]
    require(companion is None or
            (REVISION.fullmatch(companion["revision"]) and companion["association"] == "asserted"),
            "Standalone companion source must be explicitly asserted")
    kind = binding["kind"]
    require(kind in {"package", "thin", "shaded", "plugin-execution"}, "Unsupported subject kind")
    artifact = subject / ("artifact.zip" if kind == "package" else "artifact.jar")
    inventory = subject / "inventory.cdx.json"
    require(sha(artifact) == binding["artifact"]["sha256"], "Artifact digest mismatch")
    require(sha(inventory) == binding["inventory"]["sha256"], "Inventory digest mismatch")

    payload = inventory.read_bytes()
    bom = json.loads(payload)
    require(bom["bomFormat"] == "CycloneDX" and bom["specVersion"] == "1.7", "Expected CycloneDX 1.7")
    root = bom["metadata"]["component"]
    if kind == "package":
        require(package_bom(artifact) == payload, "Inventory differs from embedded Package BOM")


    seen_refs = set()
    known, outside = defaultdict(list), []
    for component in [root, *bom.get("components", [])]:
        ref = component["bom-ref"]
        require(ref and ref not in seen_refs, f"Missing or duplicate BOM reference: {ref}")
        seen_refs.add(ref)
        purl = component.get("purl", "")
        if component is root:
            role = "subject"
        elif kind == "package":
            role = "external-provider" if component.get("isExternal") else "bundled"
        elif parse_qs(urlsplit(purl).query).get("type") == ["pom"]:
            role = "platform-constraint"
        elif kind == "shaded" and "project_path" in parse_qs(urlsplit(purl).query):
            role = "bundled-first-party"
        else:
            role = {"shaded": "bundled", "thin": "external-runtime", "plugin-execution": "plugin-execution"}[kind]
        entry = {"bomRef": ref, "role": role, "name": component["name"], "type": component["type"]}
        if purl.startswith("pkg:maven/"):
            entry["inventoryPurl"] = purl
            known[purl_key(purl)].append(entry)
        if role == "platform-constraint" or not purl.startswith("pkg:maven/"):
            outside.append(entry)
    expected = {purl for purl, rows in known.items() if any(row["role"] != "platform-constraint" for row in rows)}
    require(expected, "Inventory contains no expected runtime Maven identities")
    gaps = [
        item["bomRef"] for item in outside
        if kind == "package" and item["type"] == "library"
    ]
    return binding, inventory, known, expected, outside, gaps


def validate_feed(cache):
    metadata = json.loads((cache / "db/metadata.json").read_bytes())
    return {"metadata": metadata, "sha256": sha(cache / "db/trivy.db")}


def require_fresh(feed):
    metadata = feed["metadata"]
    now = datetime.now(timezone.utc)
    updated = datetime.fromisoformat(metadata["UpdatedAt"])
    next_update = datetime.fromisoformat(metadata["NextUpdate"])
    require(metadata["Version"] == 2 and
            now - timedelta(hours=24) <= updated <= now <= next_update,
            "Stale or invalid Trivy vulnerability database metadata")


def run(command, out, env, name):
    start = time.monotonic()
    with (out / f"{name}.json").open("wb") as result, (out / f"{name}.log").open("wb") as log:
        subprocess.run(command, cwd=out, env=env, stdout=result, stderr=log, check=True, timeout=180)
    return round(time.monotonic() - start, 3)


def correlate(purl, aliases, evidence, known, findings):
    require(purl in known, f"Finding has no matching Maven occurrence: {purl}")
    require(isinstance(aliases, list) and aliases and all(isinstance(alias, str) and alias for alias in aliases),
            "Invalid advisory aliases")
    for occurrence in known[purl]:
        occurrence_aliases = set(aliases)
        matches = [
            entry for entry in findings
            if entry["bomRef"] == occurrence["bomRef"] and set(entry["aliases"]).intersection(aliases)
        ]
        for match in matches:
            occurrence_aliases.update(match["aliases"])
        evidence_rows = [item for match in matches for item in match["evidence"]]
        for match in matches:
            findings.remove(match)
        findings.append({**occurrence, "purl": purl, "aliases": sorted(occurrence_aliases),
                         "evidence": [*evidence_rows, evidence]})


def scan_subject(command, flags, out, env, subject, manual, report, name):
    binding, inventory, known, expected, outside, gaps = occurrences(subject)
    snapshot = out / f"{name}.inventory.cdx.json"
    shutil.copyfile(inventory, snapshot)
    require(sha(snapshot) == binding["inventory"]["sha256"], "Inventory changed during scan setup")
    report.update(binding=binding, outsideRequiredRecognition=outside, inventoryGaps=gaps)
    findings = []
    report["findings"] = findings
    report["scanSeconds"] = run(
        [*command, "sbom", *flags, "--skip-db-update", "--skip-java-db-update", "--skip-vex-repo-update",
         "--offline-scan", "--scanners", "vuln", "--list-all-pkgs", "--ignorefile", "",
         "--format", "json", "--exit-code", "0", str(snapshot)],
        out, env, f"{name}.trivy",
    )
    raw = json.loads((out / f"{name}.trivy.json").read_bytes())
    recognized = set()
    unmapped = []
    for result in raw.get("Results") or []:
        for package in result.get("Packages") or []:
            recognized.add(purl_key((package.get("Identifier") or {}).get("PURL") or "<missing PURL>"))
        for finding in result.get("Vulnerabilities") or []:
            purl = purl_key((finding.get("PkgIdentifier") or {}).get("PURL") or "")
            if purl not in known:
                unmapped.append(finding["VulnerabilityID"])
                continue
            correlate(
                purl, [finding["VulnerabilityID"]],
                {"origin": "trivy", "severity": finding["Severity"], "fixedVersion": finding.get("FixedVersion")},
                known, findings,
            )
    for advisory in manual:
        purl = purl_key(advisory["purl"])
        if purl in known:
            require(advisory["severity"] and advisory["source"], "Publisher evidence needs a source and severity")
            correlate(purl, advisory["aliases"],
                      {"origin": "publisher", "source": advisory["source"], "severity": advisory["severity"]},
                      known, findings)

    missing, unexpected = sorted(expected - recognized), sorted(recognized - known.keys())
    report.update(
        recognized=sorted(recognized & known.keys()), missingRecognition=missing,
        unexpectedRecognition=unexpected, unmappedFindings=unmapped,
    )
    require(not (missing or unexpected or unmapped or gaps), "Incomplete inventory or scanner recognition")


def reassess(args):
    os.umask(0o077)
    out = args.output.resolve()
    out.mkdir()
    report = {
        "startedUtc": datetime.now(timezone.utc).isoformat(),
        "status": "incomplete",
        "scopeLimits": LIMITS,
        "subjects": [],
    }
    cache = args.cache.resolve()
    try:
        # Fail before any feed access if a retained subject has the wrong bytes.
        for subject in args.subjects:
            occurrences(subject)
        publisher_snapshot = out / "publisher-evidence.json"
        shutil.copyfile(args.publisher_evidence, publisher_snapshot)
        manual = json.loads(publisher_snapshot.read_bytes())
        require(isinstance(manual, list), "Expected an array of publisher evidence")
        for advisory in manual:
            require(advisory["purl"].startswith("pkg:maven/") and advisory["aliases"] and
                    advisory["severity"] and advisory["source"], "Invalid publisher evidence")
        report["publisherEvidenceSha256"] = sha(publisher_snapshot)
        trivy = shutil.which("trivy")
        require(trivy, "Trivy executable required")
        env = {key: value for key, value in os.environ.items() if not key.startswith("TRIVY_")}
        env["TMPDIR"] = str(out)
        # Trivy uses public OCI mirrors. Keep their requests independent of host registry credentials.
        registry_config = out / "docker-config"
        registry_config.mkdir()
        env["DOCKER_CONFIG"] = str(registry_config)
        report["trivyVersion"] = subprocess.check_output(
            [trivy, "--version"], env=env, text=True, timeout=15).splitlines()[0]
        report["trivySha256"] = sha(Path(trivy))
        command = [trivy, "--cache-dir", str(cache), "--config", ""]
        flags = ["--skip-version-check", "--disable-telemetry", "--timeout", "120s"]
        if not args.cached:
            report["dbRefreshSeconds"] = run([*command, "image", *flags, "--download-db-only"], out, env, "db-refresh")
        report["vulnerabilityDb"] = validate_feed(cache)
        require_fresh(report["vulnerabilityDb"])

        for index, subject in enumerate(args.subjects, 1):
            item = {"input": str(subject), "status": "incomplete"}
            report["subjects"].append(item)
            try:
                scan_subject(command, flags, out, env, subject, manual, item, f"subject-{index}")
                item["status"] = "matches-requiring-triage" if item["findings"] else "no-advisory-matches"
            except EVIDENCE_ERRORS as error:
                item["error"] = str(error)
        require(validate_feed(cache) == report["vulnerabilityDb"], "Trivy database changed during reassessment")
        require_fresh(report["vulnerabilityDb"])
        statuses = {item["status"] for item in report["subjects"]}
        if "incomplete" not in statuses:
            report["status"] = "matches-requiring-triage" if "matches-requiring-triage" in statuses else "no-advisory-matches"
    except EVIDENCE_ERRORS as error:
        report["error"] = str(error)
        for item in report["subjects"]:
            item["status"] = "incomplete"
    finally:
        write_json(out / "summary.json", report)
    print(f'{report["status"]} — {out / "summary.json"}')
    return int(report["status"] == "incomplete")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path, help="new directory for private reassessment evidence")
    parser.add_argument("subjects", type=Path, nargs="+", help="retained artifact and inventory directories")
    parser.add_argument("--cache", type=Path, required=True, help="dedicated Trivy cache for this assessment")
    parser.add_argument("--cached", action="store_true", help="use a retained database without refreshing; freshness still applies")
    parser.add_argument("--publisher-evidence", type=Path, required=True, help="private JSON file of unresolved, exact-PURL advisory matches")
    try:
        return reassess(parser.parse_args())
    except OSError as error:
        print(f"Execution failed without a complete report: {error}", file=sys.stderr)
        return 2


if __name__ == "__main__":
    raise SystemExit(main())
