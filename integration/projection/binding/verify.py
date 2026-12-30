#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""Exercise the Canvas adapter with finished Engine and companion publications."""

import argparse
import hashlib
import io
import json
import os
from pathlib import Path
import shutil
import subprocess
import xml.etree.ElementTree as ET
from zipfile import ZipFile


FIXTURE = Path(__file__).resolve().parent
ENGINE = FIXTURE.parents[2]
FIXTURE_VERSION = '0.1.0'
ENGINE_VERSION = os.environ['ORG_GRADLE_PROJECT_schelmEngineVersion']
MANIFESTS_VERSION = os.environ['ORG_GRADLE_PROJECT_schelmManifestsVersion']
OPERATOR_VERSION = '0.1.0-SNAPSHOT'
FACTS, PROJECT, OUTPUT = ('10-facts.render.groovy', '20-project.render.groovy', '30-output.render.groovy')
SUPPLIER = f'projection-supplier-{FIXTURE_VERSION}.jar'
APPLICATION = f'projection-application-package-{FIXTURE_VERSION}.zip'
OPERATOR = f'ops-package-{OPERATOR_VERSION}.zip'
TARGET = f'schelm-manifests-kubernetes-{MANIFESTS_VERSION}.jar'
BASE = f'schelm-manifests-base-{MANIFESTS_VERSION}.jar'
VIEW = 'bindingfixture/supplier/RenderView.class'
MARKER = 'io/schelm/projection/CanvasConstructor.class'
COMPILER = 'io/schelm/projection/compiler/'


def digest(contents):
    return hashlib.sha256(contents).hexdigest()


def dependencies(publication):
    ns = {'m': 'http://maven.apache.org/POM/4.0.0'}
    pom = ET.parse(f'{publication}.pom')
    maven = {
        tuple(entry.findtext(f'm:{part}', namespaces=ns) for part in ('groupId', 'artifactId', 'version', 'scope'))
        for entry in pom.findall('m:dependencies/m:dependency', ns)
    }
    metadata = json.loads(Path(f'{publication}.module').read_text())
    gradle = {
        variant['name']: {(item['group'], item['module'], item.get('version', {}).get('requires'))
                          for item in variant.get('dependencies', [])}
        for variant in metadata['variants'] if variant['name'] in ('apiElements', 'runtimeElements')
    }
    return maven, gradle


def inspect_publications(repository, supplier):
    projection = ('io.schelm', 'schelm-projection-runtime', ENGINE_VERSION)
    groovy = ('org.apache.groovy', 'groovy', '5.1.3')
    supplier_maven, supplier_gradle = dependencies(supplier / SUPPLIER.removesuffix('.jar'))
    assert supplier_maven == {(*projection, 'compile'), (*groovy, 'runtime')}, supplier_maven
    assert supplier_gradle == {'apiElements': {projection}, 'runtimeElements': {projection, groovy}}, supplier_gradle

    runtime = repository / 'io/schelm/schelm-runtime' / ENGINE_VERSION / f'schelm-runtime-{ENGINE_VERSION}'
    runtime_maven, runtime_gradle = dependencies(runtime)
    assert (*projection, 'compile') in runtime_maven
    assert all(projection in runtime_gradle[variant] for variant in ('apiElements', 'runtimeElements'))
    assert all(module != 'schelm-projection-compiler' for _, module, _, _ in runtime_maven)
    assert all(module != 'schelm-projection-compiler' for variant in runtime_gradle.values() for _, module, _ in variant)


def check_archive(jar, validation):
    assert not any(name.startswith(COMPILER) or Path(name).name in validation
                   for name in jar.namelist()), jar.filename


def inspect_package(product, supplier_jar, target_jar, base_jar, application, validation):
    with ZipFile(product) as package, ZipFile(supplier_jar) as supplier:
        assert package.read(f'lib/{SUPPLIER}') == supplier_jar.read_bytes()
        assert package.read(f'lib/{TARGET}') == target_jar.read_bytes()
        assert package.read(f'lib/{BASE}') == base_jar.read_bytes()
        application_jar = application / 'build/libs/projection-application-0.1.0.jar'
        assert package.read(f'lib/{application_jar.name}') == application_jar.read_bytes()
        assert package.read(f'render/{FACTS}') == supplier.read(f'META-INF/schelm/supplier/{FACTS}')
        assert supplier.read(f'META-INF/schelm/supplier/{FACTS}') == (
            FIXTURE / 'supplier/src/main/render' / FACTS).read_bytes()
        for script in PROJECT, OUTPUT:
            assert package.read(f'render/{script}') == (FIXTURE / 'application/src/main/render' / script).read_bytes()
        descriptor = package.read('package.yaml').decode()
        assert [line.strip() for line in descriptor.splitlines() if '.render.groovy"' in line] == [
            f'- "{entry}"' for entry in (FACTS, PROJECT, OUTPUT)]
        jars = [name for name in package.namelist() if name.endswith('.jar')]
        assert sorted(jars) == sorted(f'lib/{name}' for name in (SUPPLIER, TARGET, BASE, application_jar.name))
        for jar in jars:
            with ZipFile(io.BytesIO(package.read(jar))) as library:
                check_archive(library, validation)
                assert (VIEW in library.namelist()) == (jar == f'lib/{SUPPLIER}')
                assert MARKER not in library.namelist()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('repository', type=Path, help='isolated Engine, manifests and Operator Maven repository')
    parser.add_argument('evidence', type=Path, help='new directory for copied builds, logs and outputs')
    parser.add_argument('--offline', action='store_true', help='use a Gradle cache with all fixture dependencies')
    args = parser.parse_args()
    repository = args.repository.resolve(strict=True)
    evidence = args.evidence.resolve()
    evidence.mkdir()
    java = Path(os.environ['JAVA_HOME']) / 'bin/java'
    cli = ENGINE / 'modules/cli/build/libs/schelm-cli.jar'
    supplier, application = (evidence / name for name in ('supplier', 'application'))
    for build in supplier, application:
        shutil.copytree(FIXTURE / build.name, build, ignore=shutil.ignore_patterns('build', '.gradle'))
    revision = subprocess.check_output(['git', '-C', ENGINE, 'show', '-s', '--format=%H %T'], text=True)
    (evidence / 'engine-revision.txt').write_text(revision)

    def invoke(label, args, expected=None, output=None):
        result = subprocess.run(args, stdout=subprocess.PIPE, stderr=subprocess.PIPE)
        log = evidence / f'{label}.log'
        log.write_bytes(result.stdout + result.stderr)
        if output is not None:
            output.write_bytes(result.stdout)
        print(f'{label} (exit {result.returncode})', flush=True)
        if expected is None:
            assert result.returncode == 0, log
        else:
            assert result.returncode != 0 and expected.encode() in (result.stdout + result.stderr), log
        return result

    gradle_options = ['--offline'] if args.offline else []

    def gradle(label, project, *tasks, expected=None):
        invoke(label, [ENGINE / 'gradlew', '-p', project, '--console=plain', *gradle_options,
                       f'-Dmaven.repo.local={repository}', f'-PengineRoot={ENGINE}', *tasks], expected)

    def render(label, app_product, expected=None, phase='DECLARATION'):
        checkout = evidence / f'gitops-{label}'
        shutil.copytree(FIXTURE / 'gitops', checkout)
        packages = checkout / 'packages'
        packages.mkdir()
        shutil.copy2(app_product, packages / APPLICATION)
        shutil.copy2(ops_zip, packages / OPERATOR)
        invoke(f'{label}-operator-pin', [java, '-jar', cli, 'resolve', '--checkout', checkout,
                                         '--operations', 'default', '--write-lock'])
        invoke(f'{label}-resolve', [java, '-jar', cli, 'resolve', checkout, '--write-lock'])
        app_pin = checkout / 'locks/test/deployments/projection-fixture.lock'
        ops_pin = checkout / 'locks/test/operations/default.lock'
        reviewed = {path: path.read_bytes() for path in (app_pin, ops_pin)}
        app_digest = digest(app_product.read_bytes())
        assert f'application.sha256={app_digest}'.encode() in reviewed[app_pin]
        assert f'operator.sha256={digest(ops_zip.read_bytes())}'.encode() in reviewed[ops_pin]
        result = invoke(f'{label}-render', [java, f'-Dcanvas.fixture.packageDigest={app_digest}',
                                           '-jar', cli, '--stacktrace', 'render', checkout,
                                           '--environment', 'test'], expected, evidence / f'{label}.yaml')
        assert {path: path.read_bytes() for path in reviewed} == reviewed
        for original in (FIXTURE / 'gitops/models').iterdir():
            assert (checkout / 'models' / original.name).read_bytes() == original.read_bytes()
        for original, filename in [(app_product, APPLICATION), (ops_zip, OPERATOR)]:
            assert (packages / filename).read_bytes() == original.read_bytes()
        for product in app_product, ops_zip:
            contents = product.read_bytes()
            sha = digest(contents)
            assert (checkout / '.schelm/packages' / sha / 'product.zip').read_bytes() == contents
            prepared = checkout / '.schelm/prepared' / sha
            with ZipFile(product) as package:
                for name in package.namelist():
                    if name == 'package.yaml' or (name.startswith(('lib/', 'render/')) and not name.endswith('/')):
                        assert (prepared / name).read_bytes() == package.read(name), (product, name)
        if expected:
            assert result.returncode == 9 and f'renderer phase={phase};'.encode() in result.stderr
            assert not result.stdout and b'declaration-control-body-executed' not in result.stderr
        return result.stdout

    gradle('supplier', supplier, 'publishToMavenLocal')
    gradle('application', application, 'publishCompletePackagePublicationToMavenLocal')
    fixtures = repository / 'io/schelm/fixtures'
    supplier_publication = fixtures / 'projection-supplier' / FIXTURE_VERSION
    supplier_jar = supplier_publication / SUPPLIER
    app_zip = fixtures / 'projection-application-package' / FIXTURE_VERSION / APPLICATION
    ops_zip = repository / 'io/schelm/ops-package' / OPERATOR_VERSION / OPERATOR
    target_jar = repository / 'io/schelm/schelm-manifests-kubernetes' / MANIFESTS_VERSION / TARGET
    base_jar = repository / 'io/schelm/schelm-manifests-base' / MANIFESTS_VERSION / BASE
    base_coordinate = ('io.schelm', 'schelm-manifests-base', MANIFESTS_VERSION)
    for module in ('kubernetes', 'strimzi'):
        artifact = f'schelm-manifests-{module}'
        publication = repository / 'io/schelm' / artifact / MANIFESTS_VERSION / f'{artifact}-{MANIFESTS_VERSION}'
        maven, gradle_metadata = dependencies(publication)
        assert (*base_coordinate, 'compile') in maven
        assert all(base_coordinate in gradle_metadata[variant] for variant in ('apiElements', 'runtimeElements'))
    inspect_publications(repository, supplier_publication)
    validation = set()
    for build in [supplier, application]:
        classes = build / 'build/schelm/validation-classes'
        compiled = {path.name for path in classes.rglob('*.class')}
        assert compiled, classes
        validation.update(compiled)
    with ZipFile(cli) as archive:
        assert MARKER in archive.namelist()
        check_archive(archive, validation)
    inspect_package(app_zip, supplier_jar, target_jar, base_jar, application, validation)

    # Revalidate the very same selected text after an authored member is added.
    project_source = application / 'src/main/render' / PROJECT
    original = project_source.read_bytes()
    invalid = original.replace(b'@Project @Provides', b'@Project(value = Project.Unset) @Provides')
    assert invalid != original
    diagnostic = "@Project local does not accept member 'value'"
    # Rescan the copied build's inputs even on filesystems where Gradle misses immediate edits.
    gradle('validation-repeat', application, '--no-watch-fs', 'validateRenderScripts')
    assert ':validateRenderScripts UP-TO-DATE' in (evidence / 'validation-repeat.log').read_text()
    project_source.write_bytes(invalid)
    gradle('validation-edited', application, '--no-watch-fs', 'validateRenderScripts', expected=diagnostic)
    project_source.write_bytes(original)
    with ZipFile(app_zip) as package, ZipFile(evidence / 'invalid-project.zip', 'w') as invalid_product:
        for entry in package.infolist():
            contents = invalid if entry.filename == f'render/{PROJECT}' else package.read(entry)
            invalid_product.writestr(entry, contents)
    render('invalid-project', evidence / 'invalid-project.zip', diagnostic, 'PREPARATION')

    positive = render('published', app_zip)
    assert positive.count(b'kind: "ConfigMap"') == 1
    assert b'name: "projected"' in positive
    assert b'message: "workload-42/primary/alternate"' in positive

    visibility = evidence / 'visibility' / 'application'
    shutil.copytree(FIXTURE / 'application', visibility, ignore=shutil.ignore_patterns('build', '.gradle'))
    gradle('visibility', visibility, '-PomitSupplierClasses', 'validateRenderScripts', '--write-locks',
           expected='unable to resolve class bindingfixture.supplier.Message')
    originals = FIXTURE / 'application/src/main/render'

    def scenario(label, entries, diagnostic=None, phase='DECLARATION'):
        build = evidence / label / 'application'
        shutil.copytree(FIXTURE / 'application', build, ignore=shutil.ignore_patterns('build', '.gradle'))
        local_sources = build / 'src/main/render'
        for path in local_sources.glob('*.groovy'):
            path.unlink()
        for entry in entries:
            if entry == FACTS:
                continue
            source = (originals / entry if entry in (PROJECT, OUTPUT) else
                      FIXTURE / 'controls' / entry.replace('.render.groovy', '.groovy'))
            shutil.copy2(source, local_sources / entry)
        gradle(f'{label}-assembly', build, 'verifyPackageAssembly',
               f'-PfixtureEntries={",".join(entries)}')
        return render(label, build / 'build/distributions' / APPLICATION, diagnostic, phase)

    def control(name):
        return f'{name}.render.groovy'

    for label, entries, diagnostic in [
        ('missing-provider', [PROJECT], 'Missing declared provider'),
        ('provider-order', [PROJECT, FACTS], 'Declared provider must precede its consumer'),
        ('wrong-provider-class', [control('wrong-provider-class'), PROJECT], 'java.lang.String has a different Class identity'),
        ('same-name', [control('same-name'), control('same-name-consumer')], 'bindingfixture.supplier.Message has a different Class identity'),
        ('duplicate-key', [FACTS, control('duplicate-key'), PROJECT], 'Duplicate declared provider'),
        ('ambiguous-source', [control('ambiguous-source')], 'donor argument 1 requires exactly one @FromBinding or @Requires'),
        ('missing-binding', [control('missing-binding')], "Expected Binding variable 'missingModel'"),
        ('wrong-binding', [control('wrong-binding')], "Expected Binding variable 'model' of type bindingfixture.supplier.Message"),
        ('local-no-declaration', [FACTS, control('local'), OUTPUT], 'Missing declared provider'),
    ]:
        scenario(label, entries, diagnostic)
    scenario('promised-only', [FACTS, control('no-publication')], 'Promised value was not registered', 'SHARED')
    assert scenario('local', [FACTS, control('local')]) == positive
    assert scenario('raw-default-alias', [control('raw-default-provider'), PROJECT, OUTPUT]) == positive

    artifacts = [cli, ops_zip, target_jar, supplier_jar, app_zip]
    for module in ('schelm-runtime', 'schelm-projection-runtime', 'schelm-projection-compiler'):
        published = repository / 'io/schelm' / module / ENGINE_VERSION
        artifacts.extend(published / f'{module}-{ENGINE_VERSION}{suffix}' for suffix in ('.jar', '.pom', '.module'))
    artifacts.extend(path for build in (supplier, application) for path in sorted(build.glob('*gradle.lockfile')))
    artifacts.extend(sorted(supplier_publication.glob('*.pom')))
    artifacts.extend(sorted(supplier_publication.glob('*.module')))
    (evidence / 'sha256.txt').write_text(''.join(f'{digest(file.read_bytes())}  {file}\n' for file in artifacts))
    print('Finished Supplier, Application, CLI and binding controls passed', flush=True)


if __name__ == '__main__':
    main()
