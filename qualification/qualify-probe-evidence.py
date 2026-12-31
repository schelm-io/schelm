#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""Retain and compare the results of the two tail scheduling modes."""

import argparse
import hashlib
import json
from pathlib import Path
import re
import shutil
import xml.etree.ElementTree as ET
from zipfile import ZipFile

OPERATIONS = ('independent-operations.log',)
EXTERNAL = ('cli-groovy.txt', 'gradle-plugin.log', 'author-testing.log', 'checkout-inputs.log',
            'promotion.log', 'keycloak.log', 'kafka-access.log')
LANES = {'independentOperations': OPERATIONS, 'externalProducers': EXTERNAL}
ARMS = {'baseline': tuple(LANES), **{lane: (lane,) for lane in LANES}}
COVERAGE_MODULES = set('''klum-cli schelm-api schelm-cli schelm-cli-schema schelm-gradle-plugin
schelm-keycloak-contract schelm-kubernetes-renderer schelm-package-sbom schelm-projection-compiler
schelm-projection-runtime schelm-reference-platform-schema schelm-runtime schelm-target-support
schelm-target-yaml schelm-test-support'''.split())
COVERAGE_WITNESSES = tuple(f'gradle-plugin/plugin-coverage-{build}.exec'
                           for build in ('supplier', 'application', 'render-ide'))
EXTERNAL_RESULTS = ('gradle-plugin/results.json', 'gradle-plugin/commands.jsonl', 'author-testing/results.json',
                    'checkout-inputs/result.json', 'checkout-inputs/commands.jsonl',
                    'promotion/results.json', 'promotion/commands.jsonl')


def require(condition, message):
    if not condition:
        raise ValueError(message)


def sha(path):
    with path.open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()


def read(path):
    return json.loads(path.read_text())


def comparable(value, replacements):
    if isinstance(value, dict):
        ignored = {'elapsedSeconds', 'gradleElapsedSeconds', 'overallElapsedSeconds'}
        return {key: comparable(item, replacements) for key, item in value.items() if key not in ignored}
    if isinstance(value, list):
        return [comparable(item, replacements) for item in value]
    if isinstance(value, str):
        for source, target in replacements:
            value = value.replace(source, target)
    return value


def normalized_records(path, replacements):
    if path.suffix == '.jsonl':
        return comparable([json.loads(line) for line in path.read_text().splitlines()], replacements)
    return comparable(read(path), replacements)


def hashes(root, *patterns):
    return {path.relative_to(root).as_posix(): sha(path) for pattern in patterns
            for path in sorted(root.glob(pattern)) if path.is_file()}


def class_digests(repository):
    result = {}
    for jar_path in sorted(repository.rglob('*.jar')):
        with ZipFile(jar_path) as jar:
            for name in sorted(jar.namelist()):
                if name.endswith('.class'):
                    key = f'{jar_path.relative_to(repository)}!/{name}'
                    result[key] = hashlib.sha256(jar.read(name)).hexdigest()
    require(result, f'No published classes in {repository}')
    return result


def validate_summary(arm, summary):
    lanes = summary['lanes']
    require(summary['interruptedBy'] is None, f'{arm} was interrupted')
    require(set(lanes) == set(ARMS[arm]), f'{arm} has missing or unexpected lanes')
    for lane, outcome in lanes.items():
        require(outcome['status'] == 0, f'{arm}/{lane} failed')
        require(tuple(p['log'] for p in outcome['phases']) == LANES[lane] and
                all(p['status'] == 0 for p in outcome['phases']), f'{arm}/{lane} has incomplete phases')
        if lane == 'independentOperations':
            require(outcome.get('gradleStopStatus') == 0, f'{arm}/{lane} did not stop its private Gradle home')


def copy_required(evidence, output, *entries):
    for entry in entries:
        source = evidence / entry
        require(source.is_file() and source.stat().st_size, f'Missing or empty {source}')
        destination = output / entry
        destination.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(source, destination)


def collect(arm, evidence, output, digest):
    output.mkdir(exist_ok=True, parents=True)
    summary = read(evidence / 'qualification-tails.json')
    validate_summary(arm, summary)
    operations = 'independentOperations' in ARMS[arm]
    external = 'externalProducers' in ARMS[arm]
    ops_repo = evidence / ('independent-operations-maven' if arm == 'baseline' else 'maven-local')
    replacements = [(str(ops_repo), '<maven>'), (str(evidence / 'maven-local'), '<maven>'),
                    (str(evidence), '<evidence>'),
                    (str(Path(__file__).resolve().parents[1]), '<engine>')]
    info = {'arm': arm, 'snapshot': digest, 'summary': summary, 'controls': {}, 'outputs': {}}
    controls, outputs = info['controls'], info['outputs']
    copy_required(evidence, output, 'qualification-tails.json', 'test-time.txt', 'source-revisions.txt',
                  'product-versions.txt', 'probe-runner.txt', *(log for lane in ARMS[arm] for log in LANES[lane]))
    if operations:
        ops = evidence / 'independent-operations'
        ledger = 'independent-operations/commands.jsonl'
        copy_required(evidence, output, ledger)
        controls['operations'] = normalized_records(evidence / ledger, replacements)
        require(controls['operations'], 'Missing Independent Operations commands')
        cases = []
        junit = 'independent-operations/preparation-completeness/build/test-results/test'
        for report in sorted((evidence / junit).glob('TEST-*.xml')):
            copy_required(evidence, output, report.relative_to(evidence))
            for test in ET.parse(report).getroot().findall('testcase'):
                require(not any(test.findall(name) for name in ('failure', 'error', 'skipped')), 'Documentary case failed')
                cases.append([test.get('classname'), test.get('name')])
        require(cases, 'Missing Operations Documentary cases')
        controls['documentary'] = cases
        outputs['operations-render-and-schema'] = hashes(ops, '**/*.schema.json', '**/published/**/*.yaml', '*.yaml')
        require(outputs['operations-render-and-schema'], 'Missing Operations renders and schemas')
        outputs['operations-locks'] = hashes(ops, '**/locks/**/*.lock')
        outputs['operations-classes'] = class_digests(ops_repo)
        outputs['operations-maven'] = hashes(ops_repo, '**/*.jar', '**/*.zip', '**/*.module', '**/*.pom')
    if external:
        copy_required(evidence, output, *EXTERNAL_RESULTS, 'coverage-report.log', 'coverage-class-ids.txt', 'klum-cli-standalone.exec',
                      *COVERAGE_WITNESSES)
        for receipt in EXTERNAL_RESULTS:
            controls[receipt] = normalized_records(evidence / receipt, replacements)
            require(controls[receipt], f'Empty {receipt}')
        controls['keycloak'] = re.findall(r'(?im)^.*(?:Summary:|could not find schema|got string, want integer|qualification passed).*$',
                                          (evidence / 'keycloak.log').read_text())
        controls['keycloak'] = comparable(controls['keycloak'], replacements)
        require(controls['keycloak'], 'Missing Keycloak validation')
        for phase in ('keycloak', 'kafka-access', 'checkout-inputs', 'promotion'):
            outputs[phase] = hashes(evidence / phase, '*.yaml', 'rendered/**/*.yaml', 'rendered/**/*.json',
                                     'gitops/rendered/**/*.yaml')
            require(outputs[phase], f'Missing {phase} render outputs')
        outputs['external-classes'] = class_digests(evidence / 'maven-local')
        outputs['external-maven'] = hashes(evidence / 'maven-local', '**/*.jar', '**/*.zip', '**/*.module', '**/*.pom')
        reports = list((evidence / 'engine-coverage').glob('*.xml'))
        require({report.stem for report in reports} == COVERAGE_MODULES, 'Incomplete Engine coverage reports')
        info['coverage'] = {}
        for report in sorted(reports):
            copy_required(evidence, output, report.relative_to(evidence))
            xml = ET.parse(report).getroot()
            for session in xml.findall('sessioninfo'):
                xml.remove(session)
            info['coverage'][report.name] = hashlib.sha256(ET.canonicalize(ET.tostring(xml)).encode()).hexdigest()
    info['files'] = hashes(output, '**/*')
    (output / 'receipt.json').write_text(json.dumps(info, indent=2) + '\n')


def join(downloads, digest):
    receipts = {}
    for arm in ARMS:
        folder = downloads / f'probe-{arm}'
        receipt = read(folder / 'receipt.json')
        require(receipt['arm'] == arm and receipt['snapshot'] == digest, f'{arm} snapshot or receipt mismatch')
        validate_summary(arm, receipt['summary'])
        actual = hashes(folder, '**/*')
        del actual['receipt.json']
        require(receipt['files'] == actual, f'{arm} has corrupt or incomplete receipt files')
        receipts[arm] = receipt
    baseline = receipts['baseline']
    split_ops = receipts['independentOperations']
    split_external = receipts['externalProducers']
    for name in ('source-revisions.txt', 'product-versions.txt', 'test-time.txt', 'probe-runner.txt'):
        require(len({receipt['files'][name] for receipt in receipts.values()}) == 1, f'{name} mismatch')
    require(baseline['controls'] == split_ops['controls'] | split_external['controls'], 'Control ledger mismatch')
    require(baseline['files']['coverage-class-ids.txt'] == split_external['files']['coverage-class-ids.txt'],
            'Published JaCoCo Class ID or probe mismatch')
    require(baseline['coverage'] == split_external['coverage'], 'Normalized JaCoCo XML mismatch')
    split_outputs = split_ops['outputs'] | split_external['outputs']
    differences = {}
    require(baseline['outputs'].keys() == split_outputs.keys(), 'Output inventory mismatch')
    for name, left in baseline['outputs'].items():
        right = split_outputs[name]
        require(left.keys() == right.keys(), f'{name} has missing or unexpected outputs')
        if not name.endswith(('-maven', '-locks')):
            require(left == right, f'{name} digest mismatch')
        differences[name] = {key: [left.get(key), right.get(key)] for key in sorted(left.keys() | right.keys())
                             if left.get(key) != right.get(key)}
    result = {'snapshot': digest, 'junit': (downloads / 'probe-baseline/test-time.txt').read_text(),
              'timings': {arm: receipt['summary'] for arm, receipt in receipts.items()},
              'differenceCounts': {name: len(members) for name, members in differences.items()},
              'differences': differences}
    (downloads / 'comparison.json').write_text(json.dumps(result, indent=2) + '\n')
    print(json.dumps({key: value for key, value in result.items() if key != 'differences'}, indent=2))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('action', metavar='baseline|independentOperations|externalProducers|join',
                        choices=(*ARMS, 'join'))
    parser.add_argument('directory', type=Path)
    parser.add_argument('digest')
    parser.add_argument('--output', type=Path)
    args = parser.parse_args()
    if args.action == 'join':
        join(args.directory, args.digest)
    else:
        collect(args.action, args.directory, args.output, args.digest)


if __name__ == '__main__':
    main()
