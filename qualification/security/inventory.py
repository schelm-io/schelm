#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""Retain a finished ScHelm artifact and its CycloneDX inventory."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import shutil
import subprocess
import tempfile
from zipfile import ZipFile

EMBEDDED_BOM = "metadata/sbom.cdx.json"
REVISION = re.compile(r"[0-9a-f]{40}")

def require(condition, message):
    if not condition:
        raise ValueError(message)


def sha(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def write_json(path, data):
    path.write_text(json.dumps(data, indent=2, sort_keys=True) + "\n", encoding="utf-8")


def source_revision(root):
    def git(*args):
        return subprocess.check_output(["git", "-C", str(root), *args], text=True).strip()

    require(not git("status", "--porcelain"), f"Inventory requires a clean source checkout: {root}")
    return git("rev-parse", "HEAD")


def package_bom(path):
    with ZipFile(path) as archive:
        require(archive.namelist().count(EMBEDDED_BOM) == 1, "Expected one embedded Package BOM")
        return archive.read(EMBEDDED_BOM)


def retain(args):
    revision = source_revision(args.root)
    require(revision == args.revision, "Source revision changed after Gradle configuration")
    require(not args.companion or REVISION.fullmatch(args.companion), "Expected an exact companion Git revision")
    role = args.kind
    artifact = args.artifact

    args.output.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=args.output) as temp:
        staging = Path(temp) / "subject"
        staging.mkdir()
        artifact_name = "artifact" + artifact.suffix
        snapshot = staging / artifact_name
        shutil.copyfile(artifact, snapshot)
        artifact_sha = sha(snapshot)
        inventory = staging / "inventory.cdx.json"
        if role == "package":
            inventory.write_bytes(package_bom(snapshot))
        else:
            shutil.copyfile(args.inventory, inventory)
        binding = {
            "sourceRevision": revision,
            "companionSource": {"revision": args.companion, "association": "asserted"} if args.companion else None,
            "kind": role,
            "artifact": {"file": artifact_name, "name": artifact.name, "sha256": artifact_sha},
            "inventory": {"sha256": sha(inventory)},
        }
        write_json(staging / "binding.json", binding)
        # Portable retention directory, including unique tuples with identical artifact bytes.
        target = args.output / sha(staging / "binding.json")
        require(source_revision(args.root) == revision, "Source revision changed during inventory generation")
        if target.exists():
            for path in staging.iterdir():
                require(sha(target / path.name) == sha(path), f"Invalid retained subject: {target}")
        else:
            staging.rename(target)
    print(target.resolve())


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("root", type=Path, help="clean producing Git checkout")
    parser.add_argument("revision", help="producing revision observed before assembly")
    parser.add_argument("kind", choices=["shaded", "thin", "plugin-execution", "package"])
    parser.add_argument("artifact", type=Path, help="finished JAR or verified Package ZIP")
    parser.add_argument("output", type=Path, help="parent directory for retained subjects")
    parser.add_argument("--inventory", type=Path, help="schema-validated standard BOM for a JAR")
    parser.add_argument("--companion", help="exact companion Git revision")
    args = parser.parse_args()
    if (args.kind == "package") == bool(args.inventory):
        parser.error("Supply a validated inventory for a JAR. Packages use their embedded inventory.")
    try:
        retain(args)
    except (ValueError, KeyError, OSError, subprocess.SubprocessError) as error:
        parser.exit(1, f"{error}\n")


if __name__ == "__main__":
    main()
