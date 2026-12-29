#!/usr/bin/env python3
"""Fixed neutral expectations, independent of the semantic-to-Strimzi implementation."""
import copy
import json
import os
import subprocess
from pathlib import Path
import sys
import yaml
from jsonschema import Draft202012Validator

root = Path(__file__).resolve().parent
output = Path(sys.argv[1])
expected = json.loads((root / 'expected.json').read_text())
def verify(documents, wanted, environment):
    assert [d['kind'] for d in documents] == ['ConfigMap', 'KafkaTopic', 'KafkaTopic', 'KafkaUser']
    assert documents[0]['data'] == wanted['config']
    topics = [d for d in documents if d['kind'] == 'KafkaTopic']
    actual_topics = [[d['metadata']['name'], d['spec']['topicName'], d['spec']['partitions'], d['spec']['replicas']] for d in topics]
    assert sorted(actual_topics) == sorted(wanted['topics'])
    user = documents[-1]
    assert user['metadata']['name'] == wanted['user']
    assert user['spec']['authentication'] == wanted['authentication']
    assert user['spec']['authorization']['type'] == 'simple'
    acls = user['spec']['authorization']['acls']
    assert all(a.get('type', 'allow') == 'allow' for a in acls)
    identities = [(a['resource']['type'], a['resource']['name'], a['resource']['patternType'], a['host']) for a in acls]
    assert len(identities) == len(set(identities)), 'Duplicate emitted ACL resource declarations'
    assert all(len(a['operations']) == len(set(a['operations'])) for a in acls)
    effective = [(a['resource']['type'], a['resource']['name'], a['resource']['patternType'], op, a['host']) for a in acls for op in a['operations']]
    assert sorted(effective) == sorted(tuple(row) for row in wanted['acls'])
    for resource in topics + [user]:
        assert resource['metadata']['labels'] == {'strimzi.io/cluster': wanted['cluster'], 'neutral.example/team': 'integration'}
        assert resource['metadata']['annotations'] == {
            'neutral.example/purpose': 'qualification',
            'schelm.io/deployment-id': 'neutral-source', 'schelm.io/managed-by': 'schelm',
            'schelm.io/package': 'neutral-source', 'schelm.io/package-version': '0.1.0-SNAPSHOT',
            'schelm.io/environment': environment}

for environment, wanted in expected.items():
    documents = list(yaml.safe_load_all((output / f'{environment}.yaml').read_text()))
    verify(documents, wanted, environment)

# Exercise the actual exported Application input schema, including inherited
# Supplier types. Relational checks remain completed-Model runtime validation.
schemas = list((output / 'checkout' / 'schemas').rglob('neutral.application.SourceApplication.schema.json'))
assert len(schemas) == 1, schemas
schema = json.loads(schemas[0].read_text())
Draft202012Validator.check_schema(schema)
validator = Draft202012Validator(schema)
model = yaml.safe_load((root / 'gitops/models/application.yaml').read_text())
validator.validate(model)
for field, value in [('management', 'UNKNOWN'), ('pattern', 'WILDCARD'), ('access', 'ADMIN'), ('partitions', 0)]:
    invalid = copy.deepcopy(model)
    invalid['messaging']['source'][field] = value
    assert list(validator.iter_errors(invalid)), field
# The schema intentionally does not pretend to express these relationships.
# Exercise their real completed-Model failure through the packaged executable.
application = output / 'checkout/models/application.yaml'
original = application.read_text()
controls = [
    ('managed-prefix', lambda d: d['messaging']['source'].update(management='MANAGED')),
    ('prefix-partitions', lambda d: d['messaging']['source'].update(partitions=2)),
    ('contradictory-access', lambda d: d['messaging']['source'].update(access='WRITE')),
    ('missing-managed-partitions', lambda d: d['messaging']['existing'].update(management='MANAGED')),
]
try:
    for name, mutate in controls:
        invalid = copy.deepcopy(model)
        mutate(invalid)
        validator.validate(invalid)  # runtime-authoritative relationship, not a schema assertion
        application.write_text(yaml.safe_dump(invalid))
        result = subprocess.run([str(Path(os.environ['JAVA_HOME']) / 'bin/java'), '-jar', sys.argv[2],
                                 'render', str(output / 'checkout'), '--environment', 'test'],
                                capture_output=True, text=True, timeout=45)
        assert result.returncode == 5 and result.stdout == '', (name, result.returncode, result.stdout, result.stderr)
        assert 'Cannot complete APPLICATION_MODEL' in result.stderr, (name, result.stderr)
        if name in ('managed-prefix', 'prefix-partitions'):
            assert 'neutral.supplier.SourcePrefix' in result.stderr, (name, result.stderr)
finally:
    application.write_text(original)
# The typed complete Environment is loaded by the platform, not a renderer adapter.
environment_path = output / 'checkout/models/test.yaml'
environment_text = environment_path.read_text()
environment_model = yaml.safe_load(environment_text)
environment_schemas = list((output / 'checkout/schemas').rglob('io.schelm.ops.OpsEnvironment.builder-body.schema.json'))
assert len(environment_schemas) == 1, environment_schemas
schema_document = json.loads(environment_schemas[0].read_text())
Draft202012Validator.check_schema(schema_document)
environment_validator = Draft202012Validator(schema_document)
environment_validator.validate(environment_model)

sharing = json.loads((root / 'sharing-expected.json').read_text())
try:
    for mode in ['shared', 'qualified']:
        for name, case in sharing.items():
            shared_model = copy.deepcopy(model)
            for key, values in case['model'].items():
                shared_model['messaging'][key].update(values)
            selected = copy.deepcopy(environment_model)
            facts = selected['messaging']
            facts.pop('explicitTopicNaming', None)
            facts.pop('applicationTopicNaming', None)
            if mode == 'shared':
                facts['explicitTopicNaming'] = case['names']
            else:
                facts['applicationTopicNaming'] = {'neutral-source': case['names']}
            validator.validate(shared_model)
            environment_validator.validate(selected)
            application.write_text(yaml.safe_dump(shared_model))
            environment_path.write_text(yaml.safe_dump(selected))
            result = subprocess.run([str(Path(os.environ['JAVA_HOME']) / 'bin/java'), '-jar', sys.argv[2],
                                     'render', str(output / 'checkout'), '--environment', 'test'],
                                    capture_output=True, text=True, timeout=45)
            assert result.returncode == 0, (mode, name, result.stderr)
            wanted = copy.deepcopy(expected['test'])
            wanted.update(config=case['names'], acls=case['acls'])
            verify(list(yaml.safe_load_all(result.stdout)), wanted, 'test')
            (output / f'sharing-{mode}-{name}.yaml').write_text(result.stdout)
finally:
    application.write_text(original)
    environment_path.write_text(environment_text)

# The independently assembled product selects the built-in renderer and preserves
# the exact standard Supplier helper bytes rather than a private renderer class.
from io import BytesIO
from zipfile import ZipFile
with ZipFile(output / 'checkout/packages/neutral-source-package-0.1.0-SNAPSHOT.zip') as product:
    descriptor = yaml.safe_load(product.read('package.yaml'))
    assert descriptor['renderer'] == {'script': {'bundle': 'application.yaml'}}
    assert set(descriptor['roots']) == {'application'}
    assert descriptor['roots']['application']['type'] == 'neutral.application.SourceApplication'
    schema_jar = next(p for p in product.namelist() if p.startswith('lib/supplier-schema-'))
    with ZipFile(BytesIO(product.read(schema_jar))) as schema:
        assert 'neutral/supplier/SourcePrefix.class' in schema.namelist()
        assert 'io/schelm/api/KafkaTopicProvisioning.class' not in schema.namelist()
    supplier_jar = next(p for p in product.namelist() if p.startswith('lib/schelm-reference-supplier-'))
    with ZipFile(BytesIO(product.read(supplier_jar))) as supplier:
        assert product.read('render/SupplierRender.groovy') == supplier.read('META-INF/schelm/supplier/SupplierRender.groovy')
    for member in product.namelist():
        if member.endswith('.jar'):
            with ZipFile(BytesIO(product.read(member))) as library:
                assert 'neutral/application/SourceRenderer.class' not in library.namelist()
print('Neutral Kafka built-in Script CLI test/prod passed: 8 base resources, 20 fixed base ACL tuples, 6 shared/qualified sharing journeys; unique emitted ACLs, typed schemas, original Supplier helper and 4 runtime rejection controls passed')
