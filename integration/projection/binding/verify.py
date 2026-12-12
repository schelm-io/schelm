#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""Exercise the Canvas adapter with finished Engine and companion publications."""

import argparse
import hashlib
import io
import json
import os
import re
from pathlib import Path
import shutil
import subprocess
import xml.etree.ElementTree as ET
from zipfile import ZipFile


FIXTURE = Path(__file__).resolve().parent
ENGINE = FIXTURE.parents[2]
FIXTURE_VERSION = '0.1.0'
ENGINE_VERSION = '0.1.0-SNAPSHOT'
FACTS, PROJECT, OUTPUT = ('10-facts.render.groovy', '20-project.render.groovy', '30-output.render.groovy')
SUPPLIER = f'projection-supplier-{FIXTURE_VERSION}.jar'
APPLICATION = f'projection-application-package-{FIXTURE_VERSION}.zip'
OPERATOR = f'ops-package-{ENGINE_VERSION}.zip'
TARGET = f'schelm-manifests-kubernetes-strimzi-{ENGINE_VERSION}.jar'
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


def inspect_package(product, supplier_jar, target_jar, application, validation):
    with ZipFile(product) as package, ZipFile(supplier_jar) as supplier:
        assert package.read(f'lib/{SUPPLIER}') == supplier_jar.read_bytes()
        assert package.read(f'lib/{TARGET}') == target_jar.read_bytes()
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
        assert set(jars) == {f'lib/{name}' for name in (SUPPLIER, TARGET, application_jar.name)}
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
        invoke(f'{label}-resolve', [java, '-jar', cli, 'resolve', checkout])
        lock = (checkout / 'schelm.lock').read_bytes()
        app_digest = digest(app_product.read_bytes())
        assert f'application.sha256={app_digest}'.encode() in lock
        assert f'operator.sha256={digest(ops_zip.read_bytes())}'.encode() in lock
        result = invoke(f'{label}-render', [java, f'-Dcanvas.fixture.packageDigest={app_digest}',
                                           '-jar', cli, '--stacktrace', 'render', checkout,
                                           '--environment', 'test'], expected, evidence / f'{label}.yaml')
        assert (checkout / 'schelm.lock').read_bytes() == lock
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
    ops_zip = repository / 'io/schelm/ops-package' / ENGINE_VERSION / OPERATOR
    target_jar = repository / 'io/schelm/schelm-manifests-kubernetes-strimzi' / ENGINE_VERSION / TARGET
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
    inspect_package(app_zip, supplier_jar, target_jar, application, validation)

    # The published Gradle validator and standalone runtime must diagnose the same authored error.
    project_source = application / 'src/main/render' / PROJECT
    original = project_source.read_bytes()
    marker = b'@Project @Provides'
    invalid_controls = [
        ('invalid-project', original.replace(marker, b'@Project(value = Project.Unset) @Provides'),
         "@Project local does not accept member 'value'"),
    ]
    donor_import = b'import io.schelm.renderscript.DonorSource\n'
    for label, annotations, diagnostic in [
        ('invalid-donor-members', b"@DonorSource(donor='alternate', binding='model', type=String)",
         "accepts 'type' only for a Shared source"),
        ('duplicate-donor', b"@DonorSource(donor='alternate', shared='fixture/reporting') "
                            b"@DonorSource(donor='alternate', binding='model')",
         "donor 'alternate' has a duplicate @DonorSource mapping"),
    ]:
        invalid_controls.append((label, donor_import + original.replace(marker, marker + b' ' + annotations), diagnostic))

    # Rescan the copied build's inputs even on filesystems where Gradle misses immediate edits.
    gradle('validation-repeat', application, '--no-watch-fs', 'validateRenderScripts')
    assert ':validateRenderScripts UP-TO-DATE' in (evidence / 'validation-repeat.log').read_text()
    for label, invalid, diagnostic in invalid_controls:
        assert invalid != original
        project_source.write_bytes(invalid)
        gradle(label + '-validation', application, '--no-watch-fs', 'validateRenderScripts', expected=diagnostic)
        invalid_zip = evidence / f'{label}.zip'
        with ZipFile(app_zip) as package, ZipFile(invalid_zip, 'w') as invalid_product:
            for entry in package.infolist():
                contents = invalid if entry.filename == f'render/{PROJECT}' else package.read(entry)
                invalid_product.writestr(entry, contents)
        render(label, invalid_zip, diagnostic, 'PREPARATION')
    project_source.write_bytes(original)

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

    reporting = control('reporting-input')
    mapped = scenario('mapped-reporting', [FACTS, reporting, control('mapped-reporting')])
    assert b'defaultMessage: "workload-42/primary/alternate"' in mapped
    assert b'mappedMessage: "workload-42/primary/reporting"' in mapped
    mapped_only = control('mapped-only')
    assert b'message: "workload-42/reporting/reporting"' in scenario('mapped-only', [reporting, mapped_only])
    scenario('mapped-provider-order', [mapped_only, reporting], "donor 'alternate' from Shared 'fixture/reporting'")

    # Suppliers can publish only helpers. The producer still enforces placement and emits the same parameter names.
    supplier_build = supplier / 'build.gradle'
    supplier_build.write_text(supplier_build.read_text().replace(
        "entries = ['10-facts.render.groovy']", "helpers = ['Helper.groovy']"))
    supplier_sources = supplier / 'src/main/render'
    (supplier_sources / FACTS).unlink()
    helper = supplier_sources / 'Helper.groovy'
    helper.write_text("""import io.schelm.projection.Canvas
import io.schelm.projection.Donor

@Canvas
class Helper {
    @Donor String message
}
""")
    gradle('helper-only-validation', supplier, '--no-watch-fs', 'validateRenderScripts')
    javap = java.with_name('javap')
    result = invoke('helper-only-javap', [javap, '-v', supplier / 'build/schelm/validation-classes/helpers/Helper.class'])
    assert re.search(rb'MethodParameters:\s+Name\s+Flags\s+message\s', result.stdout), result.stdout
    helper.write_text("""import io.schelm.renderscript.DonorSource

class Helper {
    void misplaced() {
        @DonorSource(donor = 'message', binding = 'model') String view
    }
}
""")
    gradle('helper-only-misplaced', supplier, '--no-watch-fs', 'validateRenderScripts',
           expected='must annotate a top-level typed @Project RenderScript local')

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
