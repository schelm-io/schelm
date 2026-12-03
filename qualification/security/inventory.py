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
from urllib.parse import quote
from zipfile import ZipFile

EMBEDDED_BOM = "metadata/sbom.cdx.json"
REVISION = re.compile(r"[0-9a-f]{40}")
WOODSTOX = "pkg:maven/com.fasterxml.woodstox/woodstox-core@7.2.0"
# This exact upstream JAR was inspected for its POM and relocated class identities.
WOODSTOX_SHA = "689f5be95f9bb369d6c0e8db99a99f930b0c48d6a69b46151782b5816c7ea820"
WOODSTOX_COMPONENTS = [
    (("com.sun.xml.bind.jaxb", "isorelax", "20090621"), "msv/org_isorelax/"),
    (("net.java.dev.msv", "xsdlib", "2022.7"), "msv_core/datatype/xsd/"),
    (("net.java.dev.msv", "msv-core", "2022.7"), "msv_core/grammar/"),
    (("relaxngDatatype", "relaxngDatatype", "20020414"), "msv/relaxng_datatype/"),
]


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


def purl(coordinate):
    group, name, version = (quote(value, safe="") for value in coordinate)
    return f"pkg:maven/{group}/{name}@{version}"


def component(ref, kind, role, name, coordinate=None, digest=None):
    item = {
        "bom-ref": ref, "type": kind, "name": name,
        "properties": [{"name": "schelm:inventory:role", "value": role}],
    }
    if coordinate:
        item.update(group=coordinate[0], name=coordinate[1], version=coordinate[2], purl=purl(coordinate))
    if digest:
        item["hashes"] = [{"alg": "SHA-256", "content": digest}]
    if role in {"external-runtime", "plugin-execution", "gradle-distribution"}:
        item.update(isExternal=True, scope="required")
    return item


def check_shadow_input(archive, jar, prefix=""):
    with ZipFile(jar) as source:
        entries = [
            name for name in source.namelist()
            if name.startswith(prefix) and name.endswith(".class") and not name.endswith("/module-info.class")
            and name != "module-info.class"
        ]
        require(entries, f"No class evidence for shading input {jar.name} {prefix}")
        for name in entries:
            require(name in archive.NameToInfo and archive.read(name) == source.read(name),
                    f"Shaded class differs from {jar.name}: {name}")


def jar_bom(record, subject_sha):
    role = record["role"]
    coordinate = record["coordinate"]
    root = component("subject", "application" if role == "shaded" else "library",
                     "subject", coordinate[1], coordinate if role != "shaded" else None, subject_sha)
    root["version"] = coordinate[2]
    rows = record["rows"]
    components = []
    edges = list(record["edges"])
    attribution = []
    archive = ZipFile(record["artifact"]) if role == "shaded" else None
    try:
        for row in rows:
            path = Path(row["file"])
            identity = row["coordinate"]
            if archive:
                check_shadow_input(archive, path)
                member_role = "bundled-first-party" if row["project"] else "bundled"
                require(identity is not None, f"Unknown Shadow input identity: {path.name}")
                if not row["project"]:
                    attribution.append("/".join([*identity, path.name]))
            elif role == "plugin-execution":
                member_role = "gradle-distribution" if row["gradleDistribution"] else "plugin-execution"
            else:
                member_role = "external-runtime"
            # For external dependencies, the producer-selected variant is evidence of coordinate
            # selection. Its byte hash must not be used as evidence of actual host selection.
            digest = sha(path) if archive else None
            item = component(row["ref"], "library", member_role, path.name, identity, digest)
            components.append(item)
            if archive and identity[:2] == ["com.fasterxml.woodstox", "woodstox-core"]:
                require(item["purl"] == WOODSTOX and digest == WOODSTOX_SHA,
                        "Woodstox changed; recheck its upstream-shaded component evidence")
                for nested, prefix in WOODSTOX_COMPONENTS:
                    check_shadow_input(archive, path, "com/ctc/wstx/shaded/" + prefix)
                    ref = f'{row["ref"]}/shaded/{purl(nested)}'
                    components.append(component(ref, "library", "bundled-upstream-shaded", nested[1], nested))
                    next(edge for edge in edges if edge["ref"] == row["ref"])["dependsOn"].append(ref)
        require(sorted(attribution) == sorted(record["attribution"]),
                "Shaded external inputs differ from the CLI attribution inputs")
    finally:
        if archive:
            archive.close()
    return {
        "bomFormat": "CycloneDX", "specVersion": "1.7", "version": 1,
        "metadata": {
            "component": root,
            "properties": [
                {"name": "schelm:inventory:configuration", "value": "runtimeClasspath"},
                {"name": "schelm:inventory:excluded", "value": "Compilation, tests, buildscript, CI, host JDK"},
                *[{"name": "schelm:inventory:platform-constraint", "value": node}
                  for node in record["platforms"]],
                *[{"name": "schelm:inventory:unrepresented-runtime-node", "value": node}
                  for node in record["graphGaps"]],
            ],
        },
        "components": sorted(components, key=lambda item: item["bom-ref"]),
        "dependencies": sorted(edges, key=lambda edge: edge["ref"]),
    }


def retain(args):
    revision = source_revision(args.root)
    require(revision == args.revision, "Source revision changed after Gradle configuration")
    require(not args.companion or REVISION.fullmatch(args.companion), "Expected an exact companion Git revision")
    if args.command == "gradle":
        record = json.loads(args.artifact.read_bytes())
        artifact = Path(record["artifact"])
        role = record["role"]
    else:
        artifact = args.artifact
        role = "package"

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
            record["artifact"] = str(snapshot)
            write_json(inventory, jar_bom(record, artifact_sha))
        binding = {
            "sourceRevision": revision,
            "companionRevision": args.companion,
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
    parser.add_argument("command", choices=["gradle", "package"])
    parser.add_argument("root", type=Path, help="clean producing Git checkout")
    parser.add_argument("artifact", type=Path, help="Gradle resolution input or verified finished Package ZIP")
    parser.add_argument("output", type=Path, help="parent directory for retained subjects")
    parser.add_argument("--revision", required=True, help="producing revision observed before assembly")
    parser.add_argument("--companion", help="exact companion Git revision")
    args = parser.parse_args()
    try:
        retain(args)
    except (ValueError, KeyError, OSError, subprocess.SubprocessError) as error:
        parser.exit(1, f"{error}\n")


if __name__ == "__main__":
    main()
