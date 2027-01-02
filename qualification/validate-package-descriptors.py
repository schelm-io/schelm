#!/usr/bin/env python3
"""Qualify emitted package.yaml bytes against the same trusted Schema's packaged JSON Schema."""

import argparse
import copy
import json
import os
from pathlib import Path
from zipfile import ZipFile

import yaml
from jsonschema import Draft202012Validator, ValidationError


SCHEMA_NAME = "io.schelm.distribution.schema.PackageSchema.schema.json"
PRODUCTS = {
    "sync-service-package": "examples/standard-applications/sync-service",
    "api-service-package": "examples/standard-applications/api-service",
    "records-api-package": "examples/standard-applications/records-api",
    "records-store-package": "examples/standard-applications/records-store",
    "records-mock-package": "examples/standard-applications/records-mock",
    "neutral-source-package": "integration/fixtures/kafka-access/application-package",
    "ops-package": "examples/reference-operator",
    "order-package": "examples/order/order-package",
    "worker-package": "examples/worker/worker-package",
    "keycloak-package": "examples/keycloak/keycloak-package",
    "keycloak-operations-package": "examples/keycloak/keycloak-operator-package",
}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    workspace = Path(__file__).resolve().parents[1]
    engine_version = os.environ["ORG_GRADLE_PROJECT_schelmEngineVersion"]
    runtime = workspace / f"modules/runtime/build/libs/schelm-runtime-{engine_version}.jar"
    with ZipFile(runtime) as archive:
        schema = json.loads(archive.read("META-INF/schelm/json-schema/" + SCHEMA_NAME))
    Draft202012Validator.check_schema(schema)
    validator = Draft202012Validator(schema)
    results = []
    application = None
    for name, project in PRODUCTS.items():
        product = workspace / project / "build/distributions" / (name + "-0.1.0-SNAPSHOT.zip")
        with ZipFile(product) as archive:
            assert "package.properties" not in archive.namelist(), product
            descriptor = yaml.safe_load(archive.read("package.yaml"))
        validator.validate(descriptor)
        results.append({"product": name, "descriptor": "package.yaml", "valid": True})
        if name == "order-package":
            application = descriptor

    # These are projected assertions. The remaining relationship checks belong
    # to the runtime Schema and are exercised through FromStruct in its tests.
    controls = {
        "unknown-root": lambda d: d.update(unknown=True),
        "unknown-role": lambda d: d["renderer"].update(unknown=True),
        "application-scope-authority": lambda d: d["targets"][0].update(scopes={d["targets"][0]["types"][0]: "namespaced"}),
        "missing-version": lambda d: d.pop("version"),
        "wrong-kind": lambda d: d.update(kind="library"),
        "wrong-format": lambda d: d.update(format="99"),
        "scalar-jars": lambda d: d.update(jars="lib/example.jar"),
        "numeric-runtime": lambda d: d.update(runtime=1),
        "missing-owner": lambda d: d["roots"]["application"].pop("jar"),
        "wrong-role-shape": lambda d: d.update(renderer=[]),
        "missing-preparation-view-owner": lambda d: d["preparation"]["views"][0].pop("jar"),
        "preparation-source-shape": lambda d: d["preparation"]["views"][0].update(sourceMember=["services", "kafka"]),
    }
    for name, mutate in controls.items():
        invalid = copy.deepcopy(application)
        mutate(invalid)
        try:
            validator.validate(invalid)
        except ValidationError:
            results.append({"control": name, "rejected": True})
        else:
            raise AssertionError("JSON Schema accepted projected negative: " + name)

    # Record admitted projection limits: runtime rejects both the missing-renderer
    # relationship (@Validate) and the empty JAR list (@Size).
    for name, mutate in {
        "kind-dependent renderer requiredness": lambda d: d.pop("renderer"),
        "collection minimum size": lambda d: d.update(jars=[]),
    }.items():
        relationship = copy.deepcopy(application)
        mutate(relationship)
        validator.validate(relationship)
        results.append({"projection-limit": name, "runtime-authoritative": True})
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(results, indent=2) + "\n")
    print(f"Qualified all {len(PRODUCTS)} emitted Package descriptors, {len(controls)} projected negatives and two documented runtime boundaries")


if __name__ == "__main__":
    main()
