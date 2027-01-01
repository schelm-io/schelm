#!/usr/bin/env python3
"""Small typed-data extension of the already-qualified external producer, using published tooling."""
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
from zipfile import ZipFile

import yaml


def main():
    repository, cli, qualified, output = [Path(x).resolve() for x in sys.argv[1:]]
    output.mkdir()
    producer = output / 'producer'
    shutil.copytree(qualified, producer, ignore=shutil.ignore_patterns('build', '.gradle', '.schelm', 'packages', 'schemas'))
    app = producer / 'application'
    schema = app / 'src/main/groovy/example/app/ServiceApplication.groovy'
    text = schema.read_text()
    model_import = 'import com.blackbuild.klum.ast.DSL\n'
    assert model_import in text and "String label = 'example'" in text
    text = text.replace(model_import, model_import + 'import com.blackbuild.klum.ast.Field\n'
                        'import com.blackbuild.klum.ast.FieldType\n')
    text = text.replace("String label = 'example'", '''@Field(FieldType.PROTECTED) String label
    @com.blackbuild.klum.ast.Required @Field(FieldType.LINK) CheckoutCatalog catalog
    @com.blackbuild.klum.ast.layer3.AutoCreate void consumeCatalog() {
        assert label == null : 'label already supplied'
        label = catalog.label
    }''')
    schema.write_text(text)
    (schema.parent / 'CheckoutCatalog.groovy').write_text('''package example.app
import com.blackbuild.klum.ast.*
@DSL class CheckoutCatalog { @Required @Struct.Required String label }
''')
    with (app / 'build.gradle').open('a') as stream:
        stream.write('''
klumSchema.jsonSchema.rootTypes.add('example.app.CheckoutCatalog')
schelmPackage.descriptor.put('inputs', [catalog:[type:'example.app.CheckoutCatalog',
    jar:'lib/example-application-9.0.0.jar', required:true]])
''')
    java = Path(os.environ['JAVA_HOME']) / 'bin/java'

    def run(name, command, success=True):
        argv = [str(arg) for arg in command]
        result = subprocess.run(argv, cwd=producer, capture_output=True, text=True)
        with (output / 'commands.jsonl').open('a') as ledger:
            ledger.write(json.dumps({'check': name, 'argv': argv, 'status': result.returncode,
                                     'expectedSuccess': success}) + '\n')
        (output / (name + '.log')).write_text(result.stdout + result.stderr)
        assert (result.returncode == 0) == success, name + '\n' + result.stderr[-10000:] + result.stdout[-10000:]
        return result.stdout

    command = [app / 'gradlew', '-p', app, '--offline', '--console=plain', '--configuration-cache',
               '--max-workers=2', '-Dmaven.repo.local=' + str(repository), 'check']
    run('producer-first', command)
    assert 'Configuration cache entry reused' in run('producer-reuse', command)
    product = app / 'build/distributions/example-application-package-1.2.0.zip'
    with ZipFile(product) as archive:
        descriptor = yaml.safe_load(archive.read('package.yaml'))
        assert descriptor['inputs']['catalog'] == dict(type='example.app.CheckoutCatalog',
            jar='lib/example-application-9.0.0.jar', schemas=['example.app.CheckoutCatalog.schema.json'], required=True)
    checkout = producer / 'gitops'
    (checkout / 'packages').mkdir(exist_ok=True)
    shutil.copy2(product, checkout / 'packages' / product.name)
    operator = qualified / 'operator/build/distributions/example-operator-package-3.2.0.zip'
    shutil.copy2(operator, checkout / 'packages' / operator.name)
    app_pin = checkout / 'locks/test/deployments/external-gradle-example.lock'
    app_pin.unlink(missing_ok=True)
    descriptor_path = checkout / 'schelm.yaml'
    descriptor_path.write_text(descriptor_path.read_text().replace('models:\n', 'models:\n  inputs: {catalog: generated/catalog.json}\n'))
    (checkout / 'generated').mkdir(exist_ok=True)
    source = checkout / 'generated/catalog.json'
    source.write_text(json.dumps(dict(label='generated-neutral')))
    run('resolve', [java, '-jar', cli, 'resolve', checkout, '--write-lock'])
    lock = app_pin.read_bytes()
    rendered = run('render-json', [java, '-jar', cli, 'render', checkout, '-e', 'test'])
    assert yaml.safe_load(rendered)['data']['label'] == 'generated-neutral'
    yaml_source = source.with_suffix('.yaml')
    yaml_source.write_text('label: generated-neutral\n')
    descriptor_path.write_text(descriptor_path.read_text().replace('catalog.json', 'catalog.yaml'))
    assert run('render-yaml', [java, '-jar', cli, 'render', checkout, '-e', 'test']) == rendered
    run('schemas', [java, '-jar', cli, 'schemas', checkout])
    assert (checkout / 'schemas/test/deployments/external-gradle-example/example.app.CheckoutCatalog.schema.json').is_file()
    destination = output / 'rendered'
    render_command = [java, '-jar', cli, 'render', checkout, '-e', 'test', '-o', destination]
    run('directory', render_command)
    previous = (destination / 'application.yaml').read_bytes()
    yaml_source.write_text('label: changed-neutral\n')
    run('changed', render_command)
    assert (destination / 'application.yaml').read_bytes() != previous
    assert yaml.safe_load((destination / 'application.yaml').read_bytes())['data']['label'] == 'changed-neutral'
    previous = (destination / 'application.yaml').read_bytes()
    yaml_source.write_text('unknown: invalid\n')
    run('invalid', render_command, success=False)
    assert (destination / 'application.yaml').read_bytes() == previous
    assert app_pin.read_bytes() == lock
    (output / 'result.json').write_text(json.dumps(dict(public_producer=True, configuration_cache=True,
        typed_yaml_json=True, packaged_schema=True, input_invalidation=True, archive_lock_unchanged=True,
        failure_preserves_output=True), indent=2) + '\n')
    print('External declared checkout inputs gate passed', flush=True)


if __name__ == '__main__':
    main()
