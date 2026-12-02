#!/usr/bin/env python3
"""Validate the real YAML inputs through their published, relative schema links."""

import argparse
import copy
import hashlib
import importlib.metadata
import json
from pathlib import Path

import yaml
from jsonschema import Draft202012Validator, ValidationError


def main():
    workspace = Path(__file__).resolve().parents[1]
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, default=workspace / "integration/reference-render/build/qualification/yaml-models.json")
    args = parser.parse_args()
    results = []
    sources = sorted(set(workspace.glob("examples/gitops/*-model/models/*.yaml")) | set(workspace.glob("examples/gitops/*-model/models/*.yml")))
    sources += sorted(workspace.glob("modules/cli/build/gitops/*-service/models/*.yaml"))
    if not sources:
        raise SystemExit("No YAML Models found")
    for source in sources:
        text = source.read_text()
        prefix = "# $schema: "
        header = text.splitlines()[0]
        if not header.startswith(prefix):
            raise SystemExit(f"{source}: missing relative schema modeline")
        reference = Path(header[len(prefix):])
        if reference.is_absolute():
            raise SystemExit(f"{source}: authoring schema path must be relative")
        schema_file = (source.parent / reference).resolve()
        if not schema_file.is_file():
            raise SystemExit(f"{source}: missing {schema_file}; run this Model project's prepareModelAuthoring task")
        schema = json.loads(schema_file.read_text())
        Draft202012Validator.check_schema(schema)
        validator = Draft202012Validator(schema)
        document = yaml.safe_load(text)
        try:
            validator.validate(document)
        except ValidationError as failure:
            pointer = "/" + "/".join(str(token).replace("~", "~0").replace("/", "~1") for token in failure.path)
            raise SystemExit(f"{source.relative_to(workspace)} at '{pointer}': {failure.message}") from None

        # The authoring contract must reject unknown root fields and wrong scalar types.
        invalid = copy.deepcopy(document)
        invalid["notAnInputOperation"] = True
        rejected = 0
        try:
            validator.validate(invalid)
        except ValidationError:
            rejected += 1
        else:
            raise AssertionError(f"{source}: unknown root field unexpectedly admitted")
        if "version" in document:
            invalid = copy.deepcopy(document)
            invalid["version"] = 123
            try:
                validator.validate(invalid)
            except ValidationError:
                rejected += 1
            else:
                raise AssertionError(f"{source}: numeric application version unexpectedly admitted")
        results.append({
            "source": str(source.relative_to(workspace)),
            "sourceSha256": hashlib.sha256(source.read_bytes()).hexdigest(),
            "schema": str(schema_file.relative_to(workspace)),
            "schemaSha256": hashlib.sha256(schema_file.read_bytes()).hexdigest(),
            "rootReference": schema["$ref"],
            "valid": True,
            "invalidDocumentsRejected": rejected,
        })
        print(f"PASS {source.relative_to(workspace)} -> {schema_file.name}")
    report = {
        "jsonschema": importlib.metadata.version("jsonschema"),
        "PyYAML": importlib.metadata.version("PyYAML"),
        "dialect": "https://json-schema.org/draft/2020-12/schema",
        "models": results,
        "limit": "Structural authoring validation; lifecycle and completed-model validation are separate.",
    }
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(report, indent=2) + "\n")
    print(f"Recorded {args.output}")


if __name__ == "__main__":
    main()
