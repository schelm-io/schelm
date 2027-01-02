#!/usr/bin/env python3
"""Opt-in author tests and actual published fixture variants; one prepared producer lane."""
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import time
from zipfile import ZipFile


def main():
    if len(sys.argv) != 4:
        raise SystemExit('Usage: qualify-author-testing.py <private-maven-repository> <new-output-directory> <prepared-external-producers>')
    repository, output, producers = [Path(a).resolve() for a in sys.argv[1:]]
    started = time.monotonic()
    output.mkdir()
    skeleton = Path(__file__).resolve().parents[1]
    supplier_checkout = output / 'supplier-checkout'
    supplier = supplier_checkout / 'libraries/reference-supplier'
    consumer = output / 'application'
    ignore = shutil.ignore_patterns('.gradle', 'build')
    shutil.copytree(skeleton / 'libraries/reference-supplier', supplier, ignore=ignore)
    shutil.copy2(skeleton / 'LICENSE', supplier_checkout / 'LICENSE')
    shutil.copytree(skeleton / 'gradle', supplier_checkout / 'gradle')
    shutil.copytree(skeleton / 'integration/external-producers/author-tests', consumer, ignore=ignore)
    results = []

    def gradle(build, name, *tasks, expected=None, maven_repository=repository):
        command = [str(build / 'gradlew'), '-p', str(build), *tasks, '--offline', '--configuration-cache',
                   '--console=plain', '--max-workers=2', '-Dmaven.repo.local=' + str(maven_repository)]
        invocation_started = time.monotonic()
        process = subprocess.run(command, text=True, stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
        duration = time.monotonic() - invocation_started
        log = process.stdout
        (output / (name + '.log')).write_text(log)
        assert (process.returncode == 0 if expected is None else process.returncode != 0 and expected in log), name + '\n' + log[-12000:]
        print('Author testing gate: ' + name + (' rejected as expected' if expected else ' passed'), flush=True)
        results.append({'check': name, 'expectedFailure': expected, 'exitCode': process.returncode, 'elapsedSeconds': round(duration, 3)})
        return log

    # Metadata-only inherited/default role checks use the same published plugin marker.
    # Sentinel versions make a competing default visible without qualifying another binary lane.
    probe = output / 'dependency-defaults'
    probe.mkdir()
    for name in ('gradlew', 'gradlew.bat', 'settings.gradle'):
        shutil.copy2(consumer / name, probe / name)
    shutil.copytree(consumer / 'gradle', probe / 'gradle')
    shutil.copy2(consumer / 'inherited-defaults.gradle', probe / 'build.gradle')
    gradle(probe, 'inherited-dependency-defaults', 'verifyInheritedDefaults')
    replay = gradle(probe, 'inherited-dependency-cache-replay', 'verifyInheritedDefaults')
    assert 'Configuration cache entry reused' in replay
    assert len((probe / 'build/inherited-defaults.txt').read_text().splitlines()) == 9

    engine_version = os.environ['ORG_GRADLE_PROJECT_schelmEngineVersion']
    supplier_jar = repository / f'io/schelm/schelm-reference-supplier/{engine_version}/schelm-reference-supplier-{engine_version}-test-fixtures.jar'
    operator_jar = repository / 'example/schelm/example-operator/2.4.0/example-operator-2.4.0-test-fixtures.jar'
    for archive in [supplier_jar, operator_jar]:
        assert archive.is_file(), archive
    with ZipFile(supplier_jar) as archive:
        assert 'io/schelm/supplier/AuthorModels.class' in archive.namelist()
        assert archive.read('author/application.yaml').decode('utf-8').find('Grüße') >= 0
    module = json.loads(supplier_jar.with_name(f'schelm-reference-supplier-{engine_version}.module').read_text())
    assert {'testFixturesApiElements', 'testFixturesRuntimeElements'} <= {v['name'] for v in module['variants']}
    assert all(c['version'] == engine_version for v in module['variants'] if v['name'].startswith('testFixtures') for c in v['capabilities'])

    # One normal project lane, then actual relocation (old source directory is removed).
    gradle(supplier, 'normal-author-tests', ':test')
    source = supplier / 'src/main/render'
    relocated = supplier / 'author-render'
    source.rename(relocated)
    build = supplier / 'build.gradle'
    build.write_text(build.read_text() + "\nschelmRender.sourceDirectory = layout.projectDirectory.dir('author-render')\n")
    # Equal bytes may stay up-to-date under relative path sensitivity; the mutation below
    # forces real execution against the relocated directory after the old path is removed.
    gradle(supplier, 'relocated-original-source', ':test')
    replay = gradle(supplier, 'relocated-cache-replay', ':test')
    assert 'Configuration cache entry reused' in replay and ':test UP-TO-DATE' in replay
    entry = relocated / '10-neutral.render.groovy'
    original = entry.read_text()
    entry.write_text(original + '\n// author-test declared input changes\n')
    changed = gradle(supplier, 'relocated-source-invalidation', ':test')
    assert 'Configuration cache entry reused' in changed and '> Task :test\n' in changed
    entry.write_text(original)
    # A valid helper edit must change behavior, not merely pass compile-only validation.
    helper = relocated / 'SupplierRender.groovy'
    helper_original = helper.read_text()
    helper.write_text(helper_original.replace('name configName', "name (configName + '-changed-source')"))
    changed = gradle(supplier, 'original-helper-rejected', ':test', expected='RenderSpec')
    assert 'Configuration cache entry reused' in changed
    helper.write_text(helper_original)
    gradle(supplier, 'source-restored', ':test')

    first = gradle(consumer, 'external-published-classes-and-resources', 'test', 'authorGraphs')
    replay = gradle(consumer, 'external-cache-replay', 'test', 'authorGraphs')
    assert 'Configuration cache entry reused' in replay and ':test UP-TO-DATE' in replay
    runtime, tests, compiler, execution = (consumer / 'build/author-graphs.txt').read_text().splitlines()
    for token in ['test-fixtures', 'schelm-test-support', 'spock', 'junit-platform-launcher', 'klum-ast-4.3.0-rc.2']:
        assert token not in runtime, (token, runtime)
    for token in [supplier_jar.name, 'example-operator-2.4.0-test-fixtures.jar',
                  'schelm-test-support', 'spock-core-2.4-groovy-5.0', 'junit-platform-launcher']:
        assert token in tests, (token, tests)
    assert 'klum-ast-4.3.0-rc.2.jar' in compiler and 'klum-ast-4.3.0-rc.2.jar' not in tests
    assert 'groovy-5.1.3.jar' in tests and 'groovy-5.1' not in tests.replace('groovy-5.1.3.jar', '')
    assert 'validation-classes' not in execution and 'classes/groovy/render' not in execution and 'classes/java/render' not in execution

    # Publish changed fixture resources under a second exact coordinate in a disposable copy.
    mutation_repository = output / 'fixture-maven'
    shutil.copytree(repository, mutation_repository)
    mutation_version = '0.1.0-fixture-resource-change'
    resource = supplier / 'src/testFixtures/resources/author/application.yaml'
    resource.write_text(resource.read_text().replace('Grüße', 'published-change'))
    build.write_text(build.read_text() + f"\nversion = '{mutation_version}'\n")
    gradle(supplier, 'publish-changed-fixture-resources', ':publishMavenJavaPublicationToMavenLocal',
           maven_repository=mutation_repository)

    consumer_build = consumer / 'build.gradle'
    original_build = consumer_build.read_text()
    original_coordinate = 'io.schelm:schelm-reference-supplier:${schelmEngineVersion}'
    assert original_build.count(original_coordinate) == 2
    consumer_build.write_text(original_build.replace(
        original_coordinate, f'io.schelm:schelm-reference-supplier:{mutation_version}'))
    changed = gradle(consumer, 'changed-fixture-resources-reach-consumer', 'test', 'authorGraphs',
                     expected='PublishedFixturesSpec', maven_repository=mutation_repository)
    assert '> Task :test FAILED' in changed
    replay = gradle(consumer, 'changed-publication-cache-replay', 'test', 'authorGraphs',
                    expected='PublishedFixturesSpec', maven_repository=mutation_repository)
    assert 'Configuration cache entry reused' in replay
    assert 'published-change' in (consumer / 'build/test-results/test/TEST-example.author.PublishedFixturesSpec.xml').read_text()
    consumer_build.write_text(original_build)
    gradle(consumer, 'original-fixture-resources-reselected', 'test', 'authorGraphs')

    consumer_build.write_text(original_build + "\napply plugin: 'io.schelm.package'\n")
    gradle(consumer, 'schema-tests-without-render-directory', 'test', 'authorGraphs', '-PfixtureDependencyMutation')
    consumer_build.write_text(original_build)
    consumer_build.write_text(original_build + "\ndependencies { spock 'org.spockframework:spock-core:2.4-groovy-5.0'; testCompileOnly 'com.blackbuild.klum.ast:klum-ast:4.3.0-rc.2' }\n")
    gradle(consumer, 'explicit-qualified-author-overrides', 'test', 'authorGraphs')
    consumer_build.write_text(original_build)
    cases = [
        ('missing-fixture-variant', "\ndependencies { testImplementation(testFixtures(\"io.schelm:schelm-api:${schelmEngineVersion}\")) }\n", 'test-fixtures'),
        ('conflicting-fixture-version', "\ndependencies { testImplementation('io.schelm:schelm-reference-supplier') { version { strictly 'unavailable-fixture-version' } } }\n", 'unavailable-fixture-version'),
        ('missing-test-compiler', "\nschelmAuthorTesting.dslSourceSets = []\n", 'Could not find class for Transformation Processor'),
        ('explicit-conflicting-compiler', "\ndependencies { testCompileOnly('com.blackbuild.klum.ast:klum-ast') { version { strictly 'unavailable-compiler' } } }\n", 'unavailable-compiler'),
    ]
    for name, suffix, expected in cases:
        consumer_build.write_text(original_build + suffix)
        gradle(consumer, name, 'compileTestGroovy', '-PfixtureDependencyMutation', expected=expected)
    consumer_build.write_text(original_build)
    gradle(consumer, 'negative-controls-restored', 'test', 'authorGraphs')

    # Check the actual products and standard BOMs produced by the normal qualification graph.
    products = list((skeleton / 'examples/standard-applications').glob('*/build/distributions/*.zip'))
    products += list((producers / 'operator/build/distributions').glob('example-operator-package-3.2.0.zip'))
    expected_products = [
        'api-service-package-0.1.0-SNAPSHOT.zip',
        'example-operator-package-3.2.0.zip',
        'records-api-package-0.1.0-SNAPSHOT.zip',
        'records-mock-package-0.1.0-SNAPSHOT.zip',
        'records-store-package-0.1.0-SNAPSHOT.zip',
        'sync-service-package-0.1.0-SNAPSHOT.zip',
    ]
    assert sorted(product.name for product in products) == expected_products, (expected_products, products)
    for product in products:
        with ZipFile(product) as archive:
            members = archive.namelist()
            bom = archive.read('metadata/sbom.cdx.json').decode('utf-8')
            assert not {'klum-ast', 'schelm-test-support', 'spock-core', 'junit-platform-launcher'} & {c['name'] for c in json.loads(bom)['components']}
            for token in ['test-fixtures', 'schelm-test-support', 'spock', 'junit-platform-launcher', 'klum-ast-4.3.0-rc.2']:
                assert token not in '\n'.join(members) and token not in bom, (product, token)
            for member in members:
                if member.startswith('lib/') and member.endswith('.jar'):
                    import io
                    with ZipFile(io.BytesIO(archive.read(member))) as jar:
                        assert not any('AuthorModels' in n or 'SupplierRenderInput' in n or 'OperatorFixtures' in n for n in jar.namelist())
    elapsed = round(time.monotonic() - started, 3)
    gradle_elapsed = round(sum(c['elapsedSeconds'] for c in results), 3)
    (output / 'results.json').write_text(json.dumps({'checks': results, 'products': [str(p) for p in products],
        'elapsedSeconds': elapsed,
        'gradleElapsedSeconds': gradle_elapsed,
        'cacheMode': 'ordinary Gradle caches; isolated Maven publications; fresh project copies',
        'publishedFixtureVersion': 'thin-library-version', 'groovy': '5.1.3', 'spock': '2.4-groovy-5.0'}, indent=2) + '\n')
    print(f'Author testing and published fixture gate passed: {output}; {len(results)} invocations; '
          f'elapsed={elapsed:.3f}s; Gradle clients={gradle_elapsed:.3f}s; ordinary caches, fresh project copies', flush=True)


if __name__ == '__main__':
    main()
