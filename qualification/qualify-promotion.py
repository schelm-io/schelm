#!/usr/bin/env python3
"""Real plugin producer -> immutable metadata promotion -> explicit CLI consumer selection."""
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
from zipfile import ZipFile, ZIP_DEFLATED
import yaml


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def main():
    if len(sys.argv) != 4:
        raise SystemExit('Usage: qualify-promotion.py <isolated-maven-repository> <cli.jar> <new-evidence-directory>')
    repository, cli, output = [Path(arg).resolve() for arg in sys.argv[1:]]
    output.mkdir()
    producer = output / 'producer'
    shutil.copytree(Path(__file__).resolve().parents[1] / 'integration/external-producers', producer, ignore=shutil.ignore_patterns('build', '.gradle'))
    java = Path(os.environ['JAVA_HOME']) / 'bin/java'
    records = []

    def run(name, args, success=True, status=None):
        argv = [str(arg) for arg in args]
        process = subprocess.run(argv, text=True, stdout=subprocess.PIPE, stderr=subprocess.PIPE)
        with (output / 'commands.jsonl').open('a') as ledger:
            ledger.write(json.dumps({'check': name, 'argv': argv, 'status': process.returncode,
                                     'expectedSuccess': success, 'expectedCode': status}) + '\n')
        (output / (name + '.stdout')).write_text(process.stdout)
        (output / (name + '.stderr')).write_text(process.stderr)
        assert (process.returncode == 0) == success, name + '\n' + process.stdout[-6000:] + process.stderr[-6000:]
        if status is not None:
            assert process.returncode == status, (name, process.returncode, status, process.stderr)
        if not success:
            assert not process.stdout, name + ': failed command wrote partial success output'
        print('Promotion gate: ' + name + (' passed' if success else ' rejected as expected'), flush=True)
        return process.stdout

    def gradle(build, name, *args):
        directory = producer / build
        return run(name, [directory / 'gradlew', '-p', directory, *args, '--offline', '--console=plain', '--max-workers=2',
                          '-Dmaven.repo.local=' + str(repository)])

    def command(name, *args, success=True, status=None):
        return run(name, [java, '-jar', cli, *args], success, (0 if success else 6) if status is None else status)

    def entries(path):
        with ZipFile(path) as zipfile:
            return {entry.filename: zipfile.read(entry) for entry in zipfile.infolist() if not entry.is_dir()}

    def patch(source, destination, changes):
        files = entries(source)
        changes(files)
        with ZipFile(destination, 'w', ZIP_DEFLATED) as zipfile:
            for name, content in files.items():
                zipfile.writestr(name, content)
        return destination

    def promote(name, source, version):
        original = source.read_bytes()
        destination, repeat = output / (name + '.zip'), output / (name + '-repeat.zip')
        report = json.loads(command(name, 'promote', source, '--to-version', version, '--output', destination, '-q'))
        repeated = json.loads(command(name + '-repeat', '-v', 'promote', source, '--to-version', version, '--output', repeat))
        assert source.read_bytes() == original
        assert destination.read_bytes() == repeat.read_bytes()
        assert report['sha256'] == repeated['sha256'] == digest(destination) != digest(source)
        assert report['version'] == version and report['archive'] == str(destination)
        before, after = entries(source), entries(destination)
        assert before.keys() == after.keys()
        for member in before:
            if member not in ('package.yaml', 'metadata/sbom.cdx.json'):
                assert before[member] == after[member], member
        descriptor_before, descriptor_after = [yaml.safe_load(files['package.yaml']) for files in (before, after)]
        assert report['id'] == descriptor_after['id'] and report['kind'] == descriptor_after['kind']
        descriptor_after['version'] = descriptor_before['version']
        assert descriptor_before == descriptor_after
        bom_before, bom_after = [json.loads(files['metadata/sbom.cdx.json']) for files in (before, after)]
        subject = bom_after['metadata']['component']
        assert subject['version'] == version and ('@' + version + '?type=zip') in subject['purl']
        subject['version'] = bom_before['metadata']['component']['version']
        subject['purl'] = bom_before['metadata']['component']['purl']
        assert bom_before == bom_after
        records.append({'check': name, 'sourceSha256': digest(source), **report, 'deterministic': True,
                        'unchangedMembers': sorted(set(before) - {'package.yaml', 'metadata/sbom.cdx.json'}),
                        'componentRecordsAndGraphUnchanged': True})
        return destination

    gradle('supplier', 'supplier-build', 'check', 'publishToMavenLocal')
    gradle('operator', 'operator-candidate-build', 'check', 'publishToMavenLocal', '-PoperatorPackageVersion=3.2.0-rc.1')
    operator_candidate = producer / 'operator/build/distributions/example-operator-package-3.2.0-rc.1.zip'
    thin = repository / 'example/schelm/example-operator/2.4.0/example-operator-2.4.0.jar'
    thin_digest = digest(thin)
    with ZipFile(thin) as jar:
        assert 'META-INF/schelm/package.properties' not in jar.namelist()
    operator_final = promote('operator-final', operator_candidate, '3.2.0')
    # This is a newly compiled Application, built after Operator promotion against the unchanged published thin JAR.
    gradle('application', 'application-requiring-promoted-final-build', 'check', 'verifyPackageAssembly', '-PpackageVersion=1.2.0-rc.1')
    assert digest(thin) == thin_digest
    candidate = producer / 'application/build/distributions/example-application-package-1.2.0-rc.1.zip'
    with ZipFile(candidate) as zipfile:
        descriptor = yaml.safe_load(zipfile.read('package.yaml'))
        bom = json.loads(zipfile.read('metadata/sbom.cdx.json'))
        assert 'requiresContracts' not in descriptor
        assert not any('example-operator@' in component.get('purl', '') for component in bom['components'])
    candidate_checkout = output / 'candidate-gitops'
    shutil.copytree(producer / 'gitops', candidate_checkout)
    (candidate_checkout / 'packages').mkdir()
    shutil.copy2(candidate, candidate_checkout / 'packages' / candidate.name)
    shutil.copy2(operator_final, candidate_checkout / 'packages/example-operator-package-3.2.0.zip')
    candidate_selection = candidate_checkout / 'schelm.yaml'
    candidate_selection.write_text(candidate_selection.read_text().replace('1.2.0', '1.2.0-rc.1'))
    command('candidate-operator-pin', 'resolve', '--checkout', candidate_checkout, '--operations', 'default', '--write-lock')
    command('candidate-resolve', 'resolve', candidate_checkout, '--write-lock')
    candidate_rendered = yaml.safe_load(command('candidate-render', 'render', candidate_checkout, '-e', 'test'))
    assert candidate_rendered['metadata']['annotations']['schelm.io/package-version'] == '1.2.0-rc.1'
    retained_candidate_selection = candidate_selection.read_bytes()
    retained_candidate_lock = (candidate_checkout / 'locks/test/deployments/external-gradle-example.lock').read_bytes()
    promoted = promote('application-final', candidate, '1.2.0')
    assert candidate_selection.read_bytes() == retained_candidate_selection
    assert (candidate_checkout / 'locks/test/deployments/external-gradle-example.lock').read_bytes() == retained_candidate_lock
    assert digest(thin) == thin_digest
    records.append({'check': 'application-independent-of-operator-promotion', 'operatorJarSha256': thin_digest})

    checkout = output / 'gitops'
    shutil.copytree(producer / 'gitops', checkout)
    packages = checkout / 'packages'; packages.mkdir()
    app_path = packages / 'example-application-package-1.2.0.zip'
    ops_path = packages / 'example-operator-package-3.2.0.zip'
    shutil.copy2(promoted, app_path); shutil.copy2(operator_final, ops_path)
    model = checkout / 'models/application.yaml'
    model_original = model.read_bytes()
    marker = output / 'MODEL_CODE_EXECUTED'
    # Deliberately invalid executable Model: rejection controls must precede Model evaluation.
    trap = checkout / 'models/trap.groovy'
    trap.write_text("new File('" + str(marker) + "').text = 'executed'\nthrow new AssertionError('MUST NOT EVALUATE')\n")
    selection = checkout / 'schelm.yaml'
    selection_original = selection.read_text()
    lock = checkout / 'locks/test/deployments/external-gradle-example.lock'
    operator_lock = checkout / 'locks/test/operations/default.lock'

    # A filename alone is never a version transition.
    shutil.copy2(candidate, app_path)
    command('renamed-stale-intrinsic-version', 'resolve', checkout, success=False)
    assert not lock.exists() and not (checkout / 'rendered').exists()
    shutil.copy2(promoted, app_path)
    # This separate checkout deliberately selects Final and creates its new reviewed pin.
    # Candidate selection and pin above remain untouched by every promotion operation.
    command('promoted-operator-pin', 'resolve', '--checkout', checkout, '--operations', 'default', '--write-lock')
    command('promoted-pair-resolve', 'resolve', checkout, '--write-lock')
    operator_pin = operator_lock.read_bytes()
    lock_bytes = lock.read_bytes()
    selection_bytes = selection.read_bytes()
    rendered = command('promoted-pair-render', 'render', checkout, '-e', 'test')
    resource = yaml.safe_load(rendered)
    assert resource['metadata']['annotations']['schelm.io/package-version'] == '1.2.0'
    assert {k: v for k, v in resource['data'].items() if k != 'application.yaml'} == {
        'image': 'example.invalid/service:42', 'region': 'west',
        'message': 'external-producer/supplier/private-leaf', 'label': 'example'}
    assert isinstance(resource['data']['application.yaml'], str)
    assert yaml.safe_load(resource['data']['application.yaml']) == yaml.safe_load(model_original)['settings']['springConfig']
    assert rendered == command('promoted-pair-replay', 'render', checkout, '-e', 'test')
    render_directory = checkout / 'rendered'
    command('promoted-pair-render-to', 'render', checkout, '-e', 'test', '--output', render_directory)
    published = {p.relative_to(render_directory): p.read_bytes() for p in render_directory.rglob('*') if p.is_file()}
    assert published
    command('promoted-pair-schemas', 'schemas', checkout)
    assert lock.read_bytes() == lock_bytes and selection.read_bytes() == selection_bytes and model.read_bytes() == model_original
    assert 'application.sha256=' + digest(app_path) in lock.read_text()
    assert 'operator.sha256=' + digest(ops_path) in operator_lock.read_text()
    assert operator_lock.read_bytes() == operator_pin
    records.append({'check': 'normal-promoted-application-and-operator-consumption', 'resource': resource,
                    'sourceAndConsumerInputsPreserved': True})

    operator_project = checkout / 'ops.schelm.yaml'
    original_project = operator_project.read_bytes()
    trap_selection = selection_original.replace('models/application.yaml', 'models/trap.groovy').encode()
    trap_bytes = trap.read_bytes()
    selection.write_bytes(trap_selection)
    try:
        # Stale digest with correct selected identity; reject before executing that Model.
        lock.write_text(lock_bytes.decode().replace(digest(app_path), digest(candidate)))
        command('stale-consumer-pin', 'render', checkout, '-e', 'test', '--output', render_directory, success=False)
        assert not marker.exists()
        lock.write_bytes(lock_bytes)

        # A different Operator version must not silently reuse the reviewed lock.
        project = yaml.safe_load(original_project)
        selected_operator = project['operatorProfiles']['default']['package']
        assert selected_operator['version'] == '3.2.0'
        assert checkout / selected_operator['location'] == ops_path and ops_path.is_file()
        selected_operator['version'] = '3.2.0-rc.1'
        changed_project = yaml.safe_dump(project).encode()
        operator_project.write_bytes(changed_project)
        command('changed-operator-selection', 'resolve', checkout, success=False, status=6)
        diagnostic = (output / 'changed-operator-selection.stderr').read_text()
        assert '[RESOLUTION]' in diagnostic
        operator_pin_path = operator_lock.relative_to(checkout)
        assert f'Operator lock {operator_pin_path} for stage test differs from the selection at operator.version' in diagnostic
        assert lock.read_bytes() == lock_bytes and operator_lock.read_bytes() == operator_pin
        assert not marker.exists() and trap.read_bytes() == trap_bytes
        assert {p.relative_to(render_directory): p.read_bytes() for p in render_directory.rglob('*') if p.is_file()} == published
        assert operator_project.read_bytes() == changed_project and selection.read_bytes() == trap_selection
    finally:
        operator_project.write_bytes(original_project)
        selection.write_bytes(selection_bytes)
        lock.write_bytes(lock_bytes)
    assert operator_project.read_bytes() == original_project and selection.read_bytes() == selection_bytes

    malformed = output / 'malformed.zip'; malformed.write_text('not a ZIP')
    def changed_descriptor(files, mutate):
        descriptor = yaml.safe_load(files['package.yaml']); mutate(descriptor)
        files['package.yaml'] = yaml.safe_dump(descriptor).encode()
    unsupported = patch(candidate, output / 'unsupported.zip', lambda f: changed_descriptor(f, lambda d: d.update(representation='source')))
    stale_bom = patch(candidate, output / 'stale-bom.zip', lambda f: f.update({'metadata/sbom.cdx.json': f['metadata/sbom.cdx.json'].replace(b'"version":"1.2.0-rc.1"', b'"version":"stale"')}))
    stale_hash = patch(candidate, output / 'stale-hash.zip', lambda f: f.update({'render/prefix.groovy': b"throw new AssertionError('MUST NOT EXECUTE')\n"}))
    malformed_bom = patch(candidate, output / 'malformed-bom.zip', lambda f: f.update({'metadata/sbom.cdx.json': b'{broken JSON'}))
    trailing_bom = patch(candidate, output / 'trailing-bom.zip', lambda f: f.update({'metadata/sbom.cdx.json': f['metadata/sbom.cdx.json'] + b' {}'}))
    for name, source, target in [('malformed', malformed, '1.2.0'), ('unsupported', unsupported, '1.2.0'),
                                 ('stale-subject', stale_bom, '1.2.0'), ('malformed-bom', malformed_bom, '1.2.0'),
                                 ('trailing-bom', trailing_bom, '1.2.0'), ('stale-component-hash', stale_hash, '1.2.0'),
                                 ('unsupported-transition', candidate, '2.0.0'), ('final-to-final', promoted, '1.2.0')]:
        destination = output / (name + '-rejected.zip')
        command(name, 'promote', source, '--to-version', target, '-o', destination, success=False)
        assert not destination.exists() and not marker.exists()
    absent_output = output / 'missing-source-rejected.zip'
    command('missing-source', 'promote', output / 'absent.zip', '--to-version', '1.2.0', '-o', absent_output,
            success=False, status=4)
    assert not absent_output.exists()
    candidate_before = candidate.read_bytes()
    failed_output = output / 'absent-parent/release.zip'
    command('missing-output-parent', 'promote', candidate, '--to-version', '1.2.0', '-o', failed_output,
            success=False, status=11)
    assert not failed_output.exists() and candidate.read_bytes() == candidate_before
    promoted_before = promoted.read_bytes()
    command('existing-output', 'promote', candidate, '--to-version', '1.2.0', '-o', promoted, success=False, status=11)
    assert promoted.read_bytes() == promoted_before
    bad_suffix = output / 'invalid-destination.tar'
    command('invalid-output-suffix', 'promote', candidate, '--to-version', '1.2.0', '-o', bad_suffix,
            success=False, status=3)
    assert not bad_suffix.exists()
    unreadable = output / 'unreadable-source.zip'
    unreadable.write_bytes(candidate_before)
    original_mode = unreadable.stat().st_mode & 0o777
    unreadable.chmod(0)
    unreadable_output = output / 'unreadable-rejected.zip'
    try:
        command('unreadable-source', 'promote', unreadable, '--to-version', '1.2.0', '-o', unreadable_output,
                success=False, status=4)
    finally:
        unreadable.chmod(original_mode)
    assert unreadable.read_bytes() == candidate_before and not unreadable_output.exists()
    for option in ('--help', '--version'):
        command('promotion-' + option[2:], 'promote', option)
    records.append({'check': 'pre-execution-negative-controls', 'controls': ['renamed-stale-intrinsic-version', 'stale-consumer-pin',
        'changed-operator-selection', 'malformed', 'unsupported', 'stale-subject', 'malformed-bom', 'trailing-bom', 'stale-component-hash', 'unsupported-transition',
        'final-to-final', 'existing-output', 'invalid-output-suffix', 'missing-source', 'unreadable-source', 'missing-output-parent'], 'modelExecutionMarkerAbsent': True})
    (output / 'results.json').write_text(json.dumps(records, indent=2) + '\n')
    print('Local immutable-component Package promotion qualification passed: ' + str(output), flush=True)


if __name__ == '__main__':
    main()
