#!/usr/bin/env python3
"""Inspect and exercise the real native RawData generated schemas after API check."""
import json
from pathlib import Path
import jsonschema

root = Path(__file__).resolve().parents[1] / 'modules/api/build/nested-config-88/schema'
for name in ('RawConfig88', 'OperationConfig88'):
    schema = json.loads((root / ('io.schelm.api.probe.' + name + '.schema.json')).read_text())
    jsonschema.Draft202012Validator.check_schema(schema)
    validator = jsonschema.Draft202012Validator(schema)
    for value in ({}, {'nested': [None, {}, [], False, 0, '8080', {'literal.dotted.key': 'value'}]},
                  {'huge': 123456789012345678901234567890, 'decimal': 1.25}):
        validator.validate({'springConfig': value})
    for value in (None, [], 'text', 1, False):
        assert list(validator.iter_errors({'springConfig': value})), (name, value)
    # Inspect the generated recursive definition, rather than accepting task success alone.
    definitions = schema.get('$defs', {})
    recursive = [v for v in definitions.values() if 'anyOf' in v and any(
        arm.get('type') == 'object' for arm in v['anyOf'])]
    assert len(recursive) == 1, definitions
    raw = recursive[0]['anyOf']
    assert {arm.get('type') for arm in raw} == {'object', 'array', 'string', 'number', 'boolean', 'null'}, raw
    assert any('$ref' in arm.get('additionalProperties', {}) for arm in raw if arm.get('type') == 'object')
    assert any('$ref' in arm.get('items', {}) for arm in raw if arm.get('type') == 'array')
print('Native generated RawData schemas: 6 positives, 10 negatives, recursive grammar inspected')
