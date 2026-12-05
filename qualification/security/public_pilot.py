#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""Operating boundary for the public C2 workflow. C1 owns assessment semantics."""
import argparse
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import time
from urllib.request import urlopen
from zipfile import BadZipFile, ZipFile

from inventory import sha, write_json
from reassess import LIMITS, occurrences

HERE = Path(__file__).parent
REPO = "repos/schelm-io/schelm"
WORKFLOW = ".github/workflows/c2-reassessment.yml"
SOURCE = "6df664235c86f894048e280e30cb58bcd4778951"
COMPANION = "5e82caf448dab9dd88653c64521691fb48894563"
CLI_SHA = "c3ee0f228954c70893d326759e72305ca863da6043ec95acc0b3538e9ea0d439"
SUBJECT_NAME = "c2-input-cli-6df66423"
COMPLETE_NAME = "c2-complete-product"
SUBJECT_FILES = ("artifact.jar", "inventory.cdx.json", "binding.json")
COMPLETE = {"no-advisory-matches", "matches-requiring-triage"}
PUBLIC_LIMITS = [*LIMITS[:3], "Feed and public publisher evidence are bounded; absence of matches is not a security guarantee."]
MAX_ARCHIVE = 32 * 1024 * 1024
ERRORS = (ValueError, KeyError, TypeError, AttributeError, OSError, BadZipFile, subprocess.SubprocessError)


def fields(value, names):
    return {name: value[name] for name in names.split() if name in value}


def github(endpoint, output=None):
    command = ["gh", "api", f"{REPO}/{endpoint}"]
    if output is None:
        return json.loads(subprocess.check_output(command, timeout=30, stderr=subprocess.DEVNULL))
    with output.open("wb") as stream:
        subprocess.run(command, stdout=stream, stderr=subprocess.DEVNULL, check=True, timeout=90)


def trusted_run(run):
    return (
        run["event"] == "workflow_dispatch" and run["head_branch"] == "main"
        and run["path"] == WORKFLOW and run["head_repository"]["full_name"] == "schelm-io/schelm"
        and run["status"] == "completed"
    )


def unpack(archive, destination, required, optional=()):
    with ZipFile(archive) as bundle:
        entries = bundle.infolist()
        names = {entry.filename for entry in entries}
        if (len(entries) != len(names) or not set(required) <= names <= set(required) | set(optional)
                or sum(entry.file_size for entry in entries) > MAX_ARCHIVE):
            raise ValueError("Unexpected archive contents")
        destination.mkdir()
        for entry in entries:
            with bundle.open(entry) as source, (destination / entry.filename).open("wb") as target:
                shutil.copyfileobj(source, target)


def retrieve(metadata, destination, required, optional=()):
    artifact_id = metadata["id"]
    if (metadata["expired"] or not 0 < metadata["size_in_bytes"] <= MAX_ARCHIVE
            or not re.fullmatch(r"sha256:[0-9a-f]{64}", metadata["digest"] or "")):
        raise ValueError("Invalid artifact receipt")
    archive = destination.with_suffix(".zip")
    github(f"actions/artifacts/{artifact_id}/zip", archive)
    if f"sha256:{sha(archive)}" != metadata["digest"]:
        raise ValueError("Actions archive digest mismatch")
    unpack(archive, destination, required, optional)


def verify_product(subject):
    binding, *_ = occurrences(subject)
    if (binding["sourceRevision"] != SOURCE or binding["kind"] != "shaded"
            or binding["artifact"] != {"file": "artifact.jar", "name": "schelm-cli.jar", "sha256": CLI_SHA}
            or binding["companionSource"] != {"revision": COMPANION, "association": "asserted"}):
        raise ValueError("Unexpected qualified subject")
    return binding


def prepare(source, destination):
    binding = verify_product(source)
    destination.mkdir()
    for name in SUBJECT_FILES:
        shutil.copyfile(source / name, destination / name)
    verify_product(destination)
    print(f"Qualified input bytes: {sum((destination / name).stat().st_size for name in SUBJECT_FILES)}")
    print(f"Inventory SHA-256: {binding['inventory']['sha256']}")


def product_subject(artifact_id, subject):
    if not re.fullmatch(r"[1-9][0-9]*", artifact_id):
        raise ValueError("An exact Actions artifact ID is required")
    metadata = github(f"actions/artifacts/{artifact_id}")
    run = github(f"actions/runs/{metadata['workflow_run']['id']}")
    if metadata["name"] != SUBJECT_NAME or not trusted_run(run) or run["conclusion"] != "success":
        raise ValueError("Untrusted preparation run")
    retrieve(metadata, subject, SUBJECT_FILES)
    verify_product(subject)
    return fields(metadata, "id digest size_in_bytes expires_at")


def control_subject(subject):
    subject.mkdir()
    url = "https://repo.maven.apache.org/maven2/org/apache/commons/commons-text/1.9/commons-text-1.9.jar"
    with urlopen(url, timeout=30) as response:
        (subject / "artifact.jar").write_bytes(response.read(256 * 1024))
    for name in ("inventory.cdx.json", "binding.json"):
        shutil.copyfile(HERE / "c2-control" / name, subject / name)
    occurrences(subject)


def previous_complete(work, binding):
    artifacts = github(f"actions/artifacts?name={COMPLETE_NAME}&per_page=5")
    for artifact in artifacts["artifacts"]:
        if artifact["name"] != COMPLETE_NAME or artifact["expired"]:
            continue
        run_id = artifact["workflow_run"]["id"]
        run = github(f"actions/runs/{run_id}")
        if not trusted_run(run) or run["conclusion"] != "success":
            continue
        destination = work / f"prior-{artifact['id']}"
        retrieve(artifact, destination, ("report.json", "inventory.cdx.json"))
        prior = json.loads((destination / "report.json").read_bytes())
        if prior["mode"] == "product" and prior["status"] in COMPLETE and prior["binding"] == binding:
            return prior, run_id
    return None, None


def public_result(raw):
    item = raw["subjects"][0] if raw["subjects"] else {}
    report = fields(raw, "startedUtc status trivyVersion trivySha256 dbRefreshSeconds publisherEvidenceSha256")
    if "vulnerabilityDb" in raw:
        report["vulnerabilityDb"] = {
            "metadata": fields(raw["vulnerabilityDb"]["metadata"], "Version UpdatedAt NextUpdate DownloadedAt"),
            "sha256": raw["vulnerabilityDb"]["sha256"],
        }
    report.update(fields(item, "recognized missingRecognition unexpectedRecognition unmappedFindings inventoryGaps scanSeconds"))
    report["outsideRequiredRecognition"] = [
        fields(row, "bomRef inventoryPurl name role type") for row in item.get("outsideRequiredRecognition", [])
    ]
    report["findings"] = [
        {**fields(match, "bomRef inventoryPurl purl role name type aliases"),
         "evidence": [fields(row, "origin severity fixedVersion source") for row in match["evidence"]]}
        for match in item.get("findings", [])
    ]
    return report


def material(report):
    return {
        (item["bomRef"], item["purl"], item["role"], tuple(sorted(item["aliases"])),
         tuple(sorted({(row["origin"], row["severity"], row.get("fixedVersion") or "") for row in item["evidence"]})))
        for item in report["findings"]
    }


def assess(mode, work, artifact_id):
    start = time.monotonic()
    work.mkdir()
    public = work / "public"
    public.mkdir()
    report = {"schema": 1, "mode": mode, "status": "execution-failure", "scopeLimits": PUBLIC_LIMITS}
    notify = True
    stage = "input-retrieval"
    try:
        if mode == "failure-control":
            stage = "no-report-control"
            raise ValueError("Deliberately omit the underlying C1 report")
        subject = work / "subject"
        if mode == "product":
            report["inputArtifact"] = product_subject(artifact_id, subject)
        else:
            control_subject(subject)
        binding, inventory, *_ = occurrences(subject)
        binding = {
            **fields(binding, "kind sourceRevision"),
            "artifact": fields(binding["artifact"], "file name sha256"),
            "inventory": fields(binding["inventory"], "sha256"),
            "companionSource": fields(binding["companionSource"], "revision association") if binding["companionSource"] else None,
        }
        report["binding"] = binding
        shutil.copyfile(inventory, public / inventory.name)

        stage = "assessment-no-report"
        raw = work / "c1"
        cache = work / "trivy-cache"
        result = subprocess.run(
            [sys.executable, str(HERE / "reassess.py"), str(raw), str(subject),
             "--cache", str(cache), "--publisher-evidence", str(HERE / "c2-control" / "publisher.json")],
            stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, timeout=420,
            env={key: value for key, value in os.environ.items() if key not in {"GH_TOKEN", "GITHUB_TOKEN"}},
        )
        summary = json.loads((raw / "summary.json").read_bytes())
        if summary["status"] == "incomplete":
            report.update(public_result(summary), failure="c1-incomplete")
        elif result.returncode == 0 and summary["status"] in COMPLETE:
            stage = "report-validation"
            assessment = public_result(summary)
            if mode == "advisory-control" and not any(
                "CVE-2022-42889" in finding["aliases"] for finding in assessment["findings"]
            ):
                report.update(status="incomplete", failure="public-control-not-recognized")
                raise ValueError("Missing public positive control")
            stage = "baseline-retrieval"
            prior, prior_run = previous_complete(work, binding) if mode == "product" else (None, None)
            changed = material(assessment) != (material(prior) if prior else set())
            notify = changed
            report.update(assessment, previousCompleteRun=prior_run, findingsChanged=changed)
        else:
            raise ValueError("Inconsistent C1 result")
        feed = cache / "db" / "trivy.db"
        report["feedCache"] = "cold"
        if feed.is_file():
            report["feedUnpackedBytes"] = feed.stat().st_size
    except ERRORS:
        report.setdefault("failure", stage)
    report["elapsedSeconds"] = round(time.monotonic() - start, 3)
    write_json(public / "report.json", report)
    count = len(report.get("findings", []))
    print(f"C2 {mode}: {report['status']}; {count} finding occurrences; {report['elapsedSeconds']} seconds")
    print(f"Public report files: {sum(path.stat().st_size for path in public.iterdir())} uncompressed bytes")
    if os.getenv("GITHUB_OUTPUT"):
        with Path(os.environ["GITHUB_OUTPUT"]).open("a") as output:
            print(f"status={report['status']}\nnotify={str(notify).lower()}\ncount={count}", file=output)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest="command", required=True)
    pack = sub.add_parser("prepare")
    pack.add_argument("subject", type=Path)
    pack.add_argument("destination", type=Path)
    scan = sub.add_parser("assess")
    scan.add_argument("mode", choices=["product", "advisory-control", "failure-control"])
    scan.add_argument("work", type=Path)
    scan.add_argument("--artifact-id", default="")
    args = parser.parse_args()
    if args.command == "prepare":
        prepare(args.subject, args.destination)
    else:
        assess(args.mode, args.work, args.artifact_id)


if __name__ == "__main__":
    main()
