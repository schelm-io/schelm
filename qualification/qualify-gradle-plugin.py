#!/usr/bin/env python3
"""Published-artifact, genuinely external Gradle producer qualification for #56."""
import ast
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess
import time
import sys
from zipfile import ZipFile, ZIP_DEFLATED

import yaml


KUBERNETES_TARGET_ROOTS = [
    'io.schelm.manifests.kubernetes.configuration.ConfigMap',
    'io.schelm.manifests.kubernetes.networking.Ingress',
    'io.schelm.manifests.kubernetes.networking.Service',
    'io.schelm.manifests.kubernetes.rbac.Role',
    'io.schelm.manifests.kubernetes.rbac.RoleBinding',
    'io.schelm.manifests.kubernetes.rbac.ServiceAccount',
    'io.schelm.manifests.kubernetes.workload.Deployment',
]
STRIMZI_TARGET_ROOTS = ['io.schelm.manifests.strimzi.topic.KafkaTopic', 'io.schelm.manifests.strimzi.user.KafkaUser']


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def render_selection_controls(gradle, checkout, repository, results):
    """Explicit-member and authority controls against published artifacts; reuse the prepared producers."""
    selection = checkout / 'render-selection'
    selection.mkdir()
    app = checkout / 'application'
    for name in ('gradlew', 'gradlew.bat', 'settings.gradle'):
        shutil.copy2(app / name, selection / name)
    shutil.copytree(app / 'gradle', selection / 'gradle')
    settings = selection / 'settings.gradle'
    settings.write_text(settings.read_text().replace("'example-application'", "'render-selection'")
                        .replace("includeGroup 'io.schelm.package'", "includeGroup 'io.schelm.package'; includeGroup 'io.schelm.supplier'"))
    source = selection / 'src/main/render'
    source.mkdir(parents=True)
    (source / 'entry.render.groovy').write_text("""import external.selection.NestedHelper
import external.selection.LiteralHelper
import io.schelm.renderscript.Provides

@groovy.transform.Field final Object initializer = failInitializer()
Object failInitializer() { throw new AssertionError('compile-only validation instantiated the Script') }
@Provides String selected = failInitializer()

throw new AssertionError('selection-entry-executed')
""")
    nested = b"package external.selection\r\n// original UTF-8: \xc3\xa4\r\nclass NestedHelper { static String value() { 'one' } }\r\n"
    literal = b"package external.selection\nclass LiteralHelper {}\n"
    archive = selection / 'supplier.jar'

    def archive_bytes(helper=nested, duplicate=False):
        import warnings
        with warnings.catch_warnings():
            warnings.simplefilter('ignore', UserWarning)
            with ZipFile(archive, 'w', ZIP_DEFLATED) as z:
                z.writestr('custom/render/nested/Helper.groovy', helper)
                z.writestr('custom/render/nested/*.groovy', literal)
                z.writestr('custom/render/nested/x.groovy', b'unselected invalid syntax: if ( {')
                if duplicate:
                    z.writestr('custom/render/nested/Helper.groovy', helper)

    archive_bytes()
    original_archive = archive.read_bytes()
    build = selection / 'build.gradle'
    original_build = """plugins { id 'io.schelm.supplier' version "${schelmEngineVersion}" }
configurations { selectedSupplier { transitive = false; canBeConsumed = false } }
dependencies { selectedSupplier files('supplier.jar') }
schelmRender {
    entries = ['entry.render.groovy']
    helpers = ['nested/Helper.groovy', 'nested/*.groovy']
    fromSupplier(configurations.selectedSupplier, 'nested/Helper.groovy', 'nested/*.groovy')
    // Deliberately set after fromSupplier: Property semantics must be order-independent.
    supplierResourcePath = 'custom/render'
}
"""
    build.write_text(original_build)
    tasks = ('validateRenderScripts', 'jar')
    first = gradle('render-selection', 'selection-first', *tasks)
    second = gradle('render-selection', 'selection-cache-reuse', *tasks)
    assert 'Configuration cache entry stored' in first and 'Configuration cache entry reused' in second
    imported = selection / 'build/schelm/imported-render'
    assert {str(p.relative_to(imported)) for p in imported.rglob('*') if p.is_file()} == {'nested/Helper.groovy', 'nested/*.groovy'}
    assert (imported / 'nested/Helper.groovy').read_bytes() == nested
    assert (imported / 'nested/*.groovy').read_bytes() == literal
    with ZipFile(next((selection / 'build/libs').glob('*.jar'))) as z:
        assert z.read('custom/render/nested/Helper.groovy') == nested
        assert z.read('custom/render/nested/*.groovy') == literal
        assert 'custom/render/nested/x.groovy' not in z.namelist()

    changed = nested.replace(b"'one'", b"'two'")
    archive_bytes(changed)
    log = gradle('render-selection', 'selection-archive-invalidation', *tasks)
    assert 'Configuration cache entry reused' in log and '> Task :selectSupplierRender1\n' in log and '> Task :validateRenderScripts\n' in log
    assert (imported / 'nested/Helper.groovy').read_bytes() == changed
    archive.write_bytes(original_archive)
    gradle('render-selection', 'selection-archive-restored', *tasks)

    # An absent exact name must fail even when the JAR contains names matching that glob.
    for name, requested in [('missing', 'missing.groovy'), ('no-glob-expansion', 'nested/?.groovy')]:
        build.write_text(original_build.replace("fromSupplier(configurations.selectedSupplier, 'nested/Helper.groovy', 'nested/*.groovy')",
                         'fromSupplier(configurations.selectedSupplier, ' + json.dumps(requested) + ')'))
        gradle('render-selection', 'selection-' + name, 'jar', expected="Missing requested Supplier resource 'custom/render/" + requested + "'")
    for index, requested in enumerate(('../escape.groovy', 'nested/../Helper.groovy', 'nested//Helper.groovy', '/nested/Helper.groovy', './nested/Helper.groovy', 'nested\\Helper.groovy')):
        build.write_text(original_build.replace("fromSupplier(configurations.selectedSupplier, 'nested/Helper.groovy', 'nested/*.groovy')",
                         'fromSupplier(configurations.selectedSupplier, ' + json.dumps(requested) + ')'))
        gradle('render-selection', 'selection-invalid-path-' + str(index), 'jar', expected="unambiguous relative '/' paths")

    build.write_text(original_build.replace("'nested/Helper.groovy', 'nested/*.groovy')", "'nested/Helper.groovy', 'nested/Helper.groovy')"))
    gradle('render-selection', 'selection-duplicate-request', 'jar', expected='Duplicate selected Supplier destination')
    build.write_text(original_build + "\nschelmRender.fromSupplier(configurations.selectedSupplier, 'nested/Helper.groovy')\n")
    gradle('render-selection', 'selection-colliding-imports', 'jar', expected='has already been copied there')
    build.write_text(original_build)
    local = source / 'nested/Helper.groovy'
    local.parent.mkdir()
    local.write_bytes(nested)
    gradle('render-selection', 'selection-local-collision', 'jar', expected='has already been copied there')
    local.unlink()
    archive_bytes(duplicate=True)
    gradle('render-selection', 'selection-duplicate-member', 'jar', expected='Ambiguous duplicate Supplier archive member')
    archive.write_bytes(original_archive)
    gradle('render-selection', 'selection-restored', *tasks)

    app_build = app / 'build.gradle'
    original_app = app_build.read_text()
    published = repository / 'example/schelm/example-application/9.0.0/example-application-9.0.0.jar'
    published_before = digest(published)
    for property_name in ('entries', 'helpers'):
        app_build.write_text(original_app + '\nschelmRender.' + property_name + ' = []\n')
        gradle('application', 'descriptor-authority-' + property_name, 'validateRenderScripts', 'publishToMavenLocal', expected='cannot be changed any further')
        assert digest(published) == published_before
    app_build.write_text(original_app)
    gradle('application', 'descriptor-authority-restored', 'validateRenderScripts', 'publishToMavenLocal')
    results.append({'check': 'exact-complete-supplier-selection-and-descriptor-authority',
                    'lateCustomPrefixConsumed': True, 'literalWildcardMember': True, 'nestedOriginalBytes': True,
                    'cacheReuseAndArchiveInvalidation': True,
                    'rejected': ['missing-member', 'glob-expansion', 'ambiguous-paths', 'duplicate-request', 'colliding-imports',
                                 'local-collision', 'duplicate-archive-member', 'conflicting-entries', 'conflicting-helpers']})


def render_behavior_controls(gradle, checkout, results):
    supplier = checkout / 'supplier'
    source = supplier / 'src/main/render'
    first = gradle('supplier', 'source-behavior-cache-first', 'test')
    second = gradle('supplier', 'source-behavior-cache-reuse', 'test')
    assert ('Configuration cache entry stored' in first or 'Configuration cache entry reused' in first) and 'Configuration cache entry reused' in second
    helper = source / 'SupplierPrefix.groovy'
    original_helper = helper.read_text()
    # Leave the old validation classes in place: behavior must follow changed ORIGINAL helper text.
    helper.write_text(original_helper.replace('external-producer', 'changed-source'))
    failed = gradle('supplier', 'source-behavior-original-helper-change', 'test', expected='SupplierRenderSourceSpec')
    assert 'Configuration cache entry reused' in failed and '> Task :validateRenderScripts' not in failed
    xml = supplier / 'build/test-results/test/TEST-example.supplier.SupplierRenderSourceSpec.xml'
    assert 'changed-source' in xml.read_text() and 'failures="1"' in xml.read_text()
    helper.write_text(original_helper)
    gradle('supplier', 'source-behavior-original-helper-restored', 'test')
    entry = source / '10-supplier.render.groovy'
    original_entry = entry.read_text()
    entry.write_text(original_entry + '\n// changed original test input\n')
    changed = gradle('supplier', 'source-behavior-entry-invalidation', 'test')
    assert 'Configuration cache entry reused' in changed and '> Task :test\n' in changed and '> Task :validateRenderScripts' not in changed
    entry.write_text(original_entry)
    gradle('supplier', 'source-behavior-entry-restored', 'test')
    results.append({'check': 'source-based-renderer-behavior-test-isolation', 'productionCompiler': 'GroovyScriptRenderer',
                    'originalHelperChangeObserved': True, 'testCacheReuseAndSourceInvalidation': True,
                    'validationTaskNotRequired': True, 'freshScriptsBindingsAndEntryNamespaces': True})


def custom_supplier_prefix_controls(gradle, checkout, repository, results):
    supplier_build = checkout / 'supplier/build.gradle'
    app_build = checkout / 'application/build.gradle'
    original_supplier = supplier_build.read_text()
    original_app = app_build.read_text()
    published = repository / 'example/schelm/example-supplier/5.1.0/example-supplier-5.1.0.jar'
    original_jar = published.read_bytes()
    supplier_build.write_text(original_supplier + "\nschelmRender.supplierResourcePath = 'custom/render'\n")
    gradle('supplier', 'custom-prefix-real-supplier-publication', 'publishToMavenLocal', cache=False)
    with ZipFile(published) as z:
        original_text = z.read('custom/render/SupplierPrefix.groovy')
        assert 'META-INF/schelm/supplier/SupplierPrefix.groovy' not in z.namelist()
    # This assignment follows the existing fromSupplier call in the actual Application build.
    app_build.write_text(original_app + "\nschelmRender.supplierResourcePath = 'custom/render'\n")
    gradle('application', 'custom-prefix-real-application-consumption', 'verifyPackageAssembly', coverage=True)
    product = checkout / 'application/build/distributions/example-application-package-1.2.0.zip'
    with ZipFile(product) as z:
        assert z.read('render/SupplierPrefix.groovy') == original_text
        assert z.read('lib/example-supplier-5.1.0.jar') == published.read_bytes()
    supplier_build.write_text(original_supplier)
    gradle('supplier', 'custom-prefix-supplier-restored', 'publishToMavenLocal', cache=False)
    app_build.write_text(original_app)
    gradle('application', 'custom-prefix-application-restored', 'verifyPackageAssembly')
    assert published.read_bytes() == original_jar
    results.append({'check': 'published-supplier-custom-prefix-application-consumption',
                    'prefixSetAfterFromSupplier': True, 'unchangedOuterHelperBytes': True, 'exactPublishedSupplierJar': True})


def render_ide_controls(gradle, checkout, results):
    """Check IDE preparation against the published plugin, without an IntelliJ installation."""
    probe = checkout / 'render-ide'
    ignored = shutil.ignore_patterns('build', '.gradle')
    shutil.copytree(checkout / 'application', probe, ignore=ignored)
    shutil.copytree(checkout / 'operator', probe / 'operator', ignore=ignored)
    operator_build = probe / 'operator/build.gradle'
    # The root build now owns the shared plugin classpath. Keep the Operator's
    # library locks, but omit its standalone buildscript lock for this fixture.
    operator_text = operator_build.read_text()
    operator_build.write_text(operator_text[:operator_text.index('buildscript {')] +
                              operator_text[operator_text.index('plugins {'):])
    settings = probe / 'settings.gradle'
    settings.write_text(settings.read_text() + "\ninclude 'operator'\n")
    build = probe / 'build.gradle'
    build.write_text(build.read_text().replace(
        "providedOperator 'example.schelm:example-operator:2.4.0'",
        "providedOperator(providers.gradleProperty('fixtureMissingOperatorClass').present"
        " ? files('operator-copy.jar') : project(':operator'))") + """
def editorEnabled = providers.gradleProperty('fixtureEditor').present
schelmRender.ideGdsl = editorEnabled
if (providers.gradleProperty('fixtureExplicitEnvironment').present) {
    schelmPackage.descriptor.get().roots.environment = [type: 'example.ops.Platform']
}
if (providers.gradleProperty('fixtureAmbiguousOperators').present) {
    dependencies { providedOperator files('operator-copy.jar') }
}
afterEvaluate {
    assert tasks.names.contains('generateRenderGdsl') == editorEnabled
    assert tasks.names.contains('prepareSchelmIde') == editorEnabled
    if (editorEnabled) {
        def root = layout.buildDirectory.dir('idea/schelm-render-gdsl').get().asFile
        assert idea.module.resourceDirs.contains(root)
        assert idea.module.generatedSourceDirs.contains(root)
        assert !sourceSets.main.resources.srcDirs.contains(root)
        assert tasks.generateRenderGdsl.group == 'schelm'
        assert tasks.prepareSchelmIde.group == 'schelm'
    }
}
""")

    gradle('render-ide', 'render-ide-opt-out', 'help', '-PsharedRun', coverage=True)
    control = probe / 'unselected.render.groovy'
    control.write_text('println "editor scope control"\n')
    flags = ('-PsharedRun', '-PfixtureEditor')
    matching = '-PrequiredOperatorVersion=2.4.0'
    first = gradle('render-ide', 'render-ide-clean-local-operator', 'clean', 'prepareSchelmIde', *flags, matching, coverage=True)
    assert 'Configuration cache entry stored' in first
    assert '> Task :operator:jar\n' in first and '> Task :packageZip' not in first
    assert (probe / 'build/classes/groovy/main/example/app/ServiceApplication.class').is_file()
    descriptor = probe / 'build/idea/schelm-render-gdsl/schelm-render.gdsl'
    text = descriptor.read_text()
    assert "def modelType = 'example.app.ServiceApplication'" in text
    assert "def environmentType = 'example.ops.Platform'" in text
    target_line = next(line for line in text.splitlines() if line.startswith('def targetTypes = '))
    assert ast.literal_eval(target_line.split(' = ', 1)[1]) == KUBERNETES_TARGET_ROOTS
    selected = next(line for line in text.splitlines() if line.startswith('def entryPaths = '))
    assert set(ast.literal_eval(selected.split(' = ', 1)[1])) == {
        (probe / 'src/shared/render/main.render.groovy').as_posix(),
        (probe / 'build/schelm/imported-render/alpha/2-config.render.groovy').as_posix(),
        (probe / 'build/schelm/imported-render/beta/2-config.render.groovy').as_posix(),
    }
    cached = gradle('render-ide', 'render-ide-cache-reuse', 'clean', 'prepareSchelmIde', *flags, matching, coverage=True)
    assert 'Configuration cache entry reused' in cached and descriptor.read_text() == text

    # Documentary example for https://github.com/schelm-io/schelm/issues/38
    # https://github.com/schelm-io/schelm/blob/main/tooling/gradle-plugin/README.md#local-renderscript-editor-metadata
    # The same independent Package producers can opt in under the IDE-only root
    # lifecycle. The direct invocations above exercise the build without Takt.
    original_build = build.read_text()
    original_settings = settings.read_text()
    script_lock = probe / 'buildscript-gradle.lockfile'
    original_lock = script_lock.read_text()
    original_operator = operator_build.read_text()
    build.write_text(original_build.replace("plugins {", """plugins {
    id 'com.blackbuild.takt.ide' version '0.1.1'""", 1) + """
assert !plugins.hasPlugin('com.blackbuild.takt.version')
tasks.named('prepareIde') {
    assert actions.empty
}
assert version == '9.0.0'
""")
    settings.write_text(original_settings.replace('        gradlePluginPortal()', '        mavenCentral()\n        gradlePluginPortal()', 1))
    script_lock.write_text(original_lock.replace('empty=', 'com.blackbuild.takt.ide:com.blackbuild.takt.ide.gradle.plugin:0.1.1=classpath\n'
                                                 'com.blackbuild.takt:takt-ide:0.1.1=classpath\nempty='))
    operator_build.write_text(original_operator + """
schelmRender.ideGdsl = providers.gradleProperty('fixtureEditor').present
""")
    subproject_descriptor = probe / 'operator/build/idea/schelm-render-gdsl/schelm-render.gdsl'
    try:
        gradle('render-ide', 'takt-ide-clean', 'clean', ':operator:clean', '-PsharedRun',
               offline=False, coverage=True)
        opted_out = gradle('render-ide', 'takt-ide-opt-out', ':prepareIde', '-PsharedRun', coverage=True)
        assert ':prepareSchelmIde' not in opted_out and not descriptor.exists() and not subproject_descriptor.exists()
        opted_in = gradle('render-ide', 'takt-ide-opt-in', ':prepareIde', *flags, matching, coverage=True)
        assert '> Task :prepareSchelmIde' in opted_in and '> Task :operator:prepareSchelmIde' in opted_in
        assert '> Task :packageZip' not in opted_in and '> Task :operator:packageZip' not in opted_in
        assert descriptor.read_text() == text and subproject_descriptor.is_file()
        ordinary = gradle('render-ide', 'takt-ide-check-and-publish-graph', 'check',
                          ':operator:publishToMavenLocal', '--dry-run', *flags, matching, coverage=True)
        assert 'prepareSchelmIde' not in ordinary and 'generateRenderGdsl' not in ordinary
    finally:
        build.write_text(original_build)
        settings.write_text(original_settings)
        script_lock.write_text(original_lock)
        operator_build.write_text(original_operator)

    gradle('render-ide', 'render-ide-operator-version-mismatch', 'generateRenderGdsl', *flags, coverage=True)
    assert "def environmentType = 'io.schelm.api.Environment'" in descriptor.read_text()
    gradle('render-ide', 'render-ide-explicit-environment', 'generateRenderGdsl', *flags, '-PfixtureExplicitEnvironment', coverage=True)
    assert "def environmentType = 'example.ops.Platform'" in descriptor.read_text()
    shutil.copy2(next((probe / 'operator/build/libs').glob('*.jar')), probe / 'operator-copy.jar')
    gradle('render-ide', 'render-ide-ambiguous-operator', 'generateRenderGdsl', *flags, matching, '-PfixtureAmbiguousOperators', coverage=True)
    assert "def environmentType = 'io.schelm.api.Environment'" in descriptor.read_text()
    operator_copy = probe / 'operator-copy.jar'
    with ZipFile(operator_copy) as jar:
        thin_descriptor = jar.read('META-INF/schelm/package.properties')
    with ZipFile(operator_copy, 'w') as jar:
        jar.writestr('META-INF/schelm/package.properties', thin_descriptor)
        jar.writestr('example/ops/Platform.class/', '')
    gradle('render-ide', 'render-ide-missing-operator-class', 'generateRenderGdsl', *flags, matching, '-PfixtureMissingOperatorClass', coverage=True)
    assert "def environmentType = 'io.schelm.api.Environment'" in descriptor.read_text()
    results.append({'check': 'render-ide-preparation', 'optIn': True, 'generatedIdeaRoot': True,
                    'selectedEntries': ['local', 'supplier', 'transitive-supplier'], 'localOperatorJar': True,
                    'operatorVersionMismatchFallback': True, 'ambiguousOperatorFallback': True, 'exactOperatorClassEntry': True,
                    'explicitEnvironmentPrecedence': True, 'configurationCacheReused': True})


def shared_order_controls(gradle, run, java, cli, checkout, repository, operator, output, results):
    """Consume declared values through a real Package assembled from published Supplier JARs."""
    application = checkout / 'application'
    product = application / 'build/distributions/example-shared-package-1.2.0.zip'
    gradle('application', 'shared-order-assembly', 'verifyPackageAssembly', '-PsharedRun')
    gitops = output / 'shared-gitops'
    shutil.copytree(checkout / 'gitops/models', gitops / 'models')
    (gitops / 'packages').mkdir()
    shutil.copy2(operator, gitops / 'packages' / operator.name)
    shutil.copy2(product, gitops / 'packages' / product.name)
    definition = (checkout / 'gitops/schelm.yaml').read_text().replace('example-application-package-', 'example-shared-package-')
    (gitops / 'schelm.yaml').write_text(definition)
    supplier = repository / 'example/schelm'
    sources = {
        'alpha/2-config.render.groovy': supplier / 'example-supplier/5.1.0/example-supplier-5.1.0.jar',
        'beta/2-config.render.groovy': supplier / 'private-leaf/5.1.0/private-leaf-5.1.0.jar',
    }
    selected = ['main.render.groovy', 'beta/2-config.render.groovy', 'alpha/2-config.render.groovy']
    with ZipFile(product) as zipfile:
        descriptor = yaml.safe_load(zipfile.read('package.yaml'))
        assert descriptor['scripts']['entries'] == selected
        assert not any('/runtime-' in path or '/example-operator-' in path for path in descriptor['jars'])
        assert zipfile.read('render/main.render.groovy') == (application / 'src/shared/render/main.render.groovy').read_bytes()
        for path, jar in sources.items():
            with ZipFile(jar) as original:
                assert zipfile.read('render/' + path) == original.read('META-INF/schelm/supplier/' + path)
            assert zipfile.read('lib/' + jar.name) == jar.read_bytes()
    run('shared-order-resolve', [java, '-jar', cli, 'resolve', gitops])
    rendered = run('shared-order-render', [java, '-jar', cli, 'render', gitops, '--environment', 'test'])
    documents = list(yaml.safe_load_all(rendered))
    assert [doc['metadata']['name'] for doc in documents] == ['beta', 'alpha']
    assert all(doc['kind'] == 'ConfigMap' and doc['data'] == {'message': 'supplier/private-leaf/example'} for doc in documents)
    results.append({'check': 'shared-run-two-suppliers-and-application',
                    'finalOrder': selected, 'originalTextAndCompleteJars': True})



def inherited_target_control(gradle, run, java, cli, checkout, repository, operator, output, results):
    application = checkout / 'application'
    product = application / 'build/distributions/example-inherited-package-1.2.0.zip'
    source = application / 'src/inherited/render/deployment.render.groovy'
    config_script = source.with_name('config-map.render.groovy')
    target = 'example.supplier.SupplierDeployment'
    supplier = repository / 'example/schelm/example-supplier/5.1.0/example-supplier-5.1.0.jar'
    manifests = manifests_jar(repository, 'kubernetes')
    base = manifests_jar(repository, 'base')
    gradle('application', 'inherited-target-assembly', 'test', 'verifyPackageAssembly', 'prepareSchelmIde',
           '-PinheritedTarget')
    entries = [source.name, config_script.name]
    with ZipFile(product) as package:
        descriptor = yaml.safe_load(package.read('package.yaml'))
        assert descriptor['targets'] == [
            {'jar': f'lib/{supplier.name}', 'types': [target]},
            {'jar': f'lib/{manifests.name}', 'types': KUBERNETES_TARGET_ROOTS},
        ]
        assert descriptor['scripts']['entries'] == entries
        for script in [source, config_script]:
            assert package.read(f'render/{script.name}') == script.read_bytes()
        components = {component['bom-ref']: component
                      for component in json.loads(package.read('metadata/sbom.cdx.json'))['components']}
        for jar in [supplier, manifests, base]:
            member = f'lib/{jar.name}'
            assert descriptor['jars'].count(member) == 1
            assert package.namelist().count(member) == 1
            assert package.read(member) == jar.read_bytes()
            assert {'alg': 'SHA-256', 'content': digest(jar)} in components[member]['hashes']

    gdsl = (application / 'build/idea/schelm-render-gdsl/schelm-render.gdsl').read_text()
    assert f'def targetTypes = {sorted([target, *KUBERNETES_TARGET_ROOTS])}' in gdsl
    assert f'def entryPaths = {sorted(script.as_posix() for script in (source, config_script))}' in gdsl

    gitops = output / 'inherited-target-gitops'
    shutil.copytree(checkout / 'gitops/models', gitops / 'models')
    (gitops / 'packages').mkdir()
    for artifact in [product, operator]:
        shutil.copy2(artifact, gitops / 'packages' / artifact.name)
    definition = (checkout / 'gitops/schelm.yaml').read_text().replace(
        'example-application-package-', 'example-inherited-package-')
    (gitops / 'schelm.yaml').write_text(definition)
    run('inherited-target-resolve', [java, '-jar', cli, 'resolve', gitops])
    rendered = run('inherited-target-render', [java, '-jar', cli, 'render', gitops, '--environment', 'test'])
    document, config = yaml.safe_load_all(rendered)
    assert document['apiVersion'] == 'apps/v1' and document['kind'] == 'Deployment'
    assert document['metadata']['name'] == 'inventory'
    assert document['spec'] == {
        'paused': False, 'replicas': 0, 'selector': {'matchLabels': {'app': 'inventory'}},
        'template': {'metadata': {'labels': {'app': 'inventory'}},
                     'spec': {
                         'containers': [
                             {'name': 'gateway', 'image': 'example/inventory-gateway:1',
                              'volumeMounts': [{'name': 'shared-truststore', 'mountPath': '/etc/ssl/certs'}]},
                             {'name': 'worker', 'image': 'example/inventory-worker:1', 'volumeMounts': [
                                 {'name': 'shared-truststore', 'mountPath': '/opt/app/truststore'},
                                 {'name': 'worker-credentials', 'mountPath': '/opt/app/credentials', 'readOnly': True},
                             ]},
                         ],
                         'volumes': [
                             {'name': 'shared-truststore', 'configMap': {'name': 'platform-ca'}},
                             {'name': 'worker-credentials', 'secret': {'secretName': 'inventory-worker'}},
                         ],
                     }},
    }
    assert config['apiVersion'] == 'v1' and config['kind'] == 'ConfigMap'
    assert config['metadata']['name'] == 'author-settings' and config['data'] == {'mode': 'test'}
    annotations = {
        'schelm.io/deployment-id': 'external-gradle-example',
        'schelm.io/managed-by': 'schelm',
        'schelm.io/package': 'example-service',
        'schelm.io/package-version': '1.2.0',
        'schelm.io/environment': 'test',
    }
    assert all(item['metadata']['annotations'] == annotations for item in (document, config))

    # Qualify the emitted documents against the maintained selections and exact originals.
    from jsonschema import Draft4Validator
    with ZipFile(manifests) as jar:
        prefix = 'META-INF/schelm/targets/'
        contract = json.loads(jar.read(prefix + 'contract.json'))
        resources = {resource['kind']: resource for resource in contract['selection']['resources']}
        pins = {pin['file']: pin['sha256'] for pin in contract['sources']}
        for item in (document, config):
            selection = resources[item['kind']]
            original = jar.read(prefix + selection['source'])
            assert hashlib.sha256(original).hexdigest() == pins[selection['source']]
            assert item['apiVersion'] == selection['apiVersion']
            Draft4Validator({'$ref': '#' + selection['pointer'],
                             'definitions': json.loads(original)['definitions']}).validate(item)
    publication = output / 'inherited-target-rendered'
    render_to_directory = [java, '-jar', cli, 'render', gitops, '--environment', 'test', '--output', publication]
    run('inherited-target-publish', render_to_directory)
    bundle = publication / 'application.yaml'
    previous = bundle.read_bytes()

    render_inputs = gitops / 'inputs'
    render_inputs.mkdir()
    original_script = source.read_text()
    invalid_script = original_script.replace('matchWorkload(identity)', 'matchWorkload(null)', 1)
    assert invalid_script != original_script
    (render_inputs / source.name).write_text(invalid_script)
    shutil.copy2(config_script, render_inputs / config_script.name)
    (gitops / 'schelm.yaml').write_text(definition + '  inputs: inputs\n')
    stdout = run('inherited-target-composite-failure', render_to_directory + ['--stacktrace'],
                 expected='field is not nullable', expected_code=9)
    diagnostic = (output / 'inherited-target-composite-failure.stderr').read_text()
    assert not stdout
    assert 'phase=FACTORY; source role=render inputs; entry=0; root=0' in diagnostic
    assert 'matchLabels' in diagnostic
    assert list(publication.iterdir()) == [bundle] and bundle.read_bytes() == previous

    classpath = os.pathsep.join(map(str, (cli, supplier, manifests, base)))
    run('inherited-target-java', [java, '-cp', classpath,
                                  application / 'src/inherited/InheritedTargetJavaProbe.java'])
    removed_operations = ("apiVersion", "nullApiVersion", "omitApiVersion", "kind", "nullKind", "omitKind")
    removed_getters = ("getApiVersion", "getKind", "getApiVersionPresence", "getKindPresence")
    operations = [f'target.{method}({argument});' for method, argument in
                  zip(removed_operations, ('"apps/v1"', '', '', '"Deployment"', '', ''))]
    getters = [f'model.{method}();' for method in removed_getters]
    calls = '\n        '.join(operations + getters)
    declaration = f"""import example.supplier.SupplierDeployment;
class RemovedIdentity {{
    static void update(SupplierDeployment.Builder<?> target, SupplierDeployment model) {{
        {calls}
    }}
}}
"""
    java_negative = output / 'RemovedIdentity.java'
    java_negative.write_text(declaration)
    groovy_negative = output / 'RemovedIdentity.groovy'
    groovy_negative.write_text(declaration.replace('class RemovedIdentity', '@groovy.transform.CompileStatic\nclass RemovedIdentity'))
    for language, command in [
        ('java', [java, '-cp', classpath, java_negative]),
        ('static-groovy', [java, '-cp', classpath, 'groovy.ui.GroovyMain', groovy_negative]),
    ]:
        label = f'inherited-target-removed-identity-{language}'
        run(label, command, expected='getApiVersion', expected_code=1)
        diagnostics = (output / (label + '.stderr')).read_text()
        assert all(method in diagnostics for method in removed_operations + removed_getters)
    results.append({'check': 'inherited-target-libraries-and-package',
                    'sha256': {artifact.name: digest(artifact) for artifact in (product, cli, supplier, manifests, base)}})


def manifests_jar(repository, module):
    version = os.environ['ORG_GRADLE_PROJECT_schelmManifestsVersion']
    artifact = f'schelm-manifests-{module}'
    return repository / 'io/schelm' / artifact / version / f'{artifact}-{version}.jar'


def local_target_libraries_control(gradle, run, java, cli, checkout, repository, operator, output, results):
    application = checkout / 'application'
    tasks = ('verifyPackageAssembly', 'prepareSchelmIde', '-PlocalTargetLibraries',
             '-PsupplierVersion=5.1.1', '-PpackageVersion=1.2.0-rc.1')
    candidate = application / 'build/distributions/example-inherited-package-1.2.0-rc.1.zip'
    project_source = application / 'custom-targets/src/main/groovy/example/targets/ProjectDeployment.groovy'
    own_source = application / 'src/targetLibraries/groovy/example/app/LocalDeployment.groovy'
    script = application / 'src/inherited/render/deployment.render.groovy'
    original_script = script.read_text()
    multi_target_script = original_script + """
render(example.app.LocalDeployment) {
    metadata { name 'local-inventory' }
    spec {
        replicas 0
        selector { matchLabels identity }
        template {
            metadata { labels identity }
            spec { containers { container { name 'app'; image 'example/inventory:1' } } }
        }
    }
}
render(example.targets.ProjectDeployment) {
    metadata { name 'project-inventory' }
    spec {
        replicas 0
        selector { matchLabels identity }
        template {
            metadata { labels identity }
            spec { containers { container { name 'app'; image 'example/inventory:1' } } }
        }
    }
}
"""
    multi_target_script += """
render(io.schelm.manifests.kubernetes.networking.Ingress) {
    metadata { name 'inventory' }
    spec {
        ingressClassName 'internal'
        rules { rule {
            host 'inventory.example.test'
            http { paths {
                path {
                    path '/'
                    pathType 'Prefix'
                    backend { service { name 'inventory'; port { name 'http' } } }
                }
            } }
        } }
    }
}
def topic = render(io.schelm.manifests.strimzi.topic.KafkaTopic) {
    metadata { name 'inventory-events' }
    spec { partitions 1 }
}
assert topic.metadata.class.is(ObjectMeta)
"""
    script.write_text(multi_target_script)
    gradle('application', 'local-target-libraries', *tasks, coverage=True)
    original_sha = digest(candidate)
    reused = gradle('application', 'local-target-libraries-cache', *tasks, coverage=True)
    assert 'Configuration cache entry reused' in reused
    assert ':scanTargetLibraries UP-TO-DATE' in reused and ':generateRenderGdsl UP-TO-DATE' in reused
    assert digest(candidate) == original_sha

    gradle('application', 'local-target-libraries-publication', 'publishCompletePackagePublicationToMavenLocal', *tasks[2:])
    published = (repository / 'example/schelm/example-inherited-package/1.2.0-rc.1' /
                 'example-inherited-package-1.2.0-rc.1.zip')
    assert digest(published) == original_sha == digest(candidate)

    supplier = repository / 'example/schelm/example-supplier/5.1.1/example-supplier-5.1.1.jar'
    project = application / 'custom-targets/build/libs/custom-targets-1.0.0.jar'
    own = application / 'build/libs/example-application-9.0.0.jar'
    central = {module: manifests_jar(repository, module) for module in ('kubernetes', 'strimzi')}
    base = manifests_jar(repository, 'base')
    base_member = f'lib/{base.name}'
    selected = {
        project: ['example.targets.ProjectDeployment'],
        own: ['example.app.LocalDeployment'],
        supplier: ['example.supplier.SupplierDeployment'],
        central['kubernetes']: KUBERNETES_TARGET_ROOTS,
        central['strimzi']: STRIMZI_TARGET_ROOTS,
    }
    expected = [{'jar': f'lib/{jar.name}', 'types': types}
                for jar, types in sorted(selected.items(), key=lambda item: item[0].name)]
    gdsl = application / 'build/idea/schelm-render-gdsl/schelm-render.gdsl'
    original_gdsl = gdsl.read_bytes()
    assert f'def targetTypes = {sorted(name for types in selected.values() for name in types)}' in original_gdsl.decode()
    with ZipFile(candidate) as package:
        descriptor = yaml.safe_load(package.read('package.yaml'))
        assert descriptor['targets'] == expected
        assert 'lib/private-leaf-5.1.1.jar' in descriptor['jars']
        assert f'lib/{central["kubernetes"].name}' in descriptor['jars']
        assert 'lib/example-supplier-5.1.0.jar' not in descriptor['jars']
        for entry in [script, script.with_name('config-map.render.groovy')]:
            assert package.read(f'render/{entry.name}') == entry.read_bytes()
        components = {component['bom-ref']: component
                      for component in json.loads(package.read('metadata/sbom.cdx.json'))['components']}
        assert descriptor['jars'].count(base_member) == 1
        assert package.namelist().count(base_member) == 1
        assert 'io.schelm.manifests.base.metadata.ObjectMeta' not in original_gdsl.decode()
        for jar in [*selected, base]:
            member = f'lib/{jar.name}'
            assert package.read(member) == jar.read_bytes()
            assert {'alg': 'SHA-256', 'content': digest(jar)} in components[member]['hashes']
        supplier_member = f'lib/{supplier.name}'
        assert components[supplier_member]['purl'] == 'pkg:maven/example.schelm/example-supplier@5.1.1'

    gradle('application', 'local-target-libraries-rootless-base', *tasks, '-PselectRootlessBase')
    with ZipFile(candidate) as package:
        rootless_descriptor = yaml.safe_load(package.read('package.yaml'))
        assert rootless_descriptor['targets'] == expected
        assert rootless_descriptor['jars'].count(base_member) == 1
        assert package.namelist().count(base_member) == 1
        assert package.read(base_member) == base.read_bytes()
        assert gdsl.read_bytes() == original_gdsl

    gitops = output / 'local-target-libraries-gitops'
    shutil.copytree(checkout / 'gitops/models', gitops / 'models')
    (gitops / 'packages').mkdir()
    shutil.copy2(operator, gitops / 'packages' / operator.name)
    promoted = gitops / 'packages/example-inherited-package-1.2.0.zip'
    run('local-target-libraries-promote', [java, '-jar', cli, 'promote', published,
                                          '--to-version', '1.2.0', '--output', promoted])
    with ZipFile(candidate) as before, ZipFile(promoted) as after:
        assert yaml.safe_load(after.read('package.yaml'))['targets'] == expected
        for member in descriptor['jars'] + ['render/deployment.render.groovy', 'render/config-map.render.groovy']:
            assert after.read(member) == before.read(member)
    definition = (checkout / 'gitops/schelm.yaml').read_text().replace(
        'example-application-package-', 'example-inherited-package-')
    (gitops / 'schelm.yaml').write_text(definition)
    publication = output / 'local-target-libraries-rendered'
    run('local-target-libraries-resolve', [java, '-jar', cli, 'resolve', gitops])
    render = [java, '-jar', cli, 'render', gitops, '--environment', 'test', '--output', publication]
    run('local-target-libraries-render', render)
    previous = {p.relative_to(publication): p.read_bytes() for p in publication.rglob('*') if p.is_file()}
    documents = list(yaml.safe_load_all(previous[Path('application.yaml')]))
    assert [(document['kind'], document['metadata']['name']) for document in documents] == [
        ('Deployment', 'inventory'), ('Deployment', 'local-inventory'), ('Deployment', 'project-inventory'),
        ('Ingress', 'inventory'), ('KafkaTopic', 'inventory-events'), ('ConfigMap', 'author-settings'),
    ]
    assert documents[-1]['data'] == {'mode': 'test'}

    route = documents[3]
    assert route['apiVersion'] == 'networking.k8s.io/v1'
    assert route['spec']['rules'][0]['http']['paths'][0]['backend'] == {
        'service': {'name': 'inventory', 'port': {'name': 'http'}},
    }

    def resolve_candidate(label):
        shutil.copy2(candidate, gitops / 'packages' / candidate.name)
        (gitops / 'schelm.yaml').write_text(definition.replace('1.2.0', '1.2.0-rc.1'))
        (gitops / 'schelm.lock').unlink()
        run(label, [java, '-jar', cli, 'resolve', gitops])

    project_text = project_source.read_text()
    own_text = own_source.read_text()
    invalid = own_source.with_name('UnusedInvalidDeployment.groovy')
    try:
        duplicate_script = multi_target_script.replace('render(example.app.LocalDeployment)', 'render(Deployment)')
        script.write_text(duplicate_script.replace("name 'local-inventory'", "name 'inventory'"))
        gradle('application', 'local-target-libraries-duplicate-assembly', *tasks)
        resolve_candidate('local-target-libraries-duplicate-resolve')
        run('local-target-libraries-duplicate-render', render, expected='DUPLICATE_RESOURCE', expected_code=10)
        assert previous == {p.relative_to(publication): p.read_bytes() for p in publication.rglob('*') if p.is_file()}
        script.write_text(original_script)
        # Keep project classes bundled while removing their direct marker.
        project_source.write_text(project_text.split('@TargetResource', 1)[0] + 'class ProjectDeployment extends Deployment {}\n')
        invalid.write_text(own_text.replace('class LocalDeployment extends Deployment {}', '''class UnusedInvalidDeployment extends Deployment {
    @io.schelm.targets.TargetField(name = 'kind', operation = 'alias', presence = 'unused',
        schemaPath = '/kind', shape = io.schelm.targets.FieldShape.SCALAR, valueType = String)
    String alias
}
'''))
        changed = gradle('application', 'local-target-libraries-changed-inputs', *tasks, coverage=True)
        assert 'Configuration cache entry reused' in changed
        assert '> Task :scanTargetLibraries\n' in changed and '> Task :generateRenderGdsl\n' in changed
        assert 'ProjectDeployment' not in gdsl.read_text() and 'UnusedInvalidDeployment' in gdsl.read_text()
        with ZipFile(candidate) as package:
            changed_targets = yaml.safe_load(package.read('package.yaml'))['targets']
        assert changed_targets == [
            ({'jar': f'lib/{own.name}', 'types': ['example.app.LocalDeployment', 'example.app.UnusedInvalidDeployment']}
             if entry['jar'] == f'lib/{own.name}' else entry)
            for entry in expected if entry['jar'] != f'lib/{project.name}'
        ]
        resolve_candidate('unused-invalid-target-resolve')
        run('unused-invalid-target-render', [*render[:3], '--stacktrace', *render[3:]],
            expected="example.app.UnusedInvalidDeployment: reserved wire name 'kind'",
            expected_code=6)
        assert previous == {p.relative_to(publication): p.read_bytes() for p in publication.rglob('*') if p.is_file()}
    finally:
        project_source.write_text(project_text)
        invalid.unlink(missing_ok=True)
        script.write_text(multi_target_script)
    gradle('application', 'local-target-libraries-restored', *tasks)
    assert gdsl.read_bytes() == original_gdsl and digest(candidate) == original_sha
    script.write_text(original_script)
    results.append({'check': 'project-own-and-conflict-selected-targets', 'targets': expected,
                    'candidateSha256': original_sha, 'promotedSha256': digest(promoted)})


def main():
    if len(sys.argv) != 4:
        raise SystemExit('Usage: qualify-gradle-plugin.py <isolated-maven-repository> <cli.jar> <new-evidence-directory>')
    repository, cli, output = [Path(a).resolve() for a in sys.argv[1:]]
    output.mkdir()
    source = Path(__file__).resolve().parents[1] / 'integration/external-producers'
    checkout = output / 'producer'
    shutil.copytree(source, checkout, ignore=shutil.ignore_patterns('build', '.gradle'))
    java = str(Path(os.environ['JAVA_HOME']) / 'bin/java')
    results = []
    engine_version = os.environ['ORG_GRADLE_PROJECT_schelmEngineVersion']
    marker = (repository / 'io/schelm/package/io.schelm.package.gradle.plugin' / engine_version /
              f'io.schelm.package.gradle.plugin-{engine_version}.pom')
    implementation = (repository / 'io/schelm/schelm-gradle-plugin' / engine_version /
                      f'schelm-gradle-plugin-{engine_version}.jar')
    assert marker.is_file() and implementation.is_file()
    with ZipFile(implementation) as plugin:
        assert not any(name.endswith('.gdsl') for name in plugin.namelist()), (
            'Published plugin exposes a raw GDSL contributor to IntelliJ')
    for build in ('operator', 'application', 'supplier'):
        text = (checkout / build / 'build.gradle').read_text() + (checkout / build / 'settings.gradle').read_text()
        assert all(token not in text for token in ('includeBuild', 'apply from:', 'withPluginClasspath', str(source.parent)))
    results.append({'check': 'published-marker-and-implementation', 'marker': str(marker), 'implementation': str(implementation), 'sha256': digest(implementation)})

    def run(name, command, cwd=checkout, expected=None, expected_code=None):
        process = subprocess.run([str(a) for a in command], cwd=cwd, text=True, stdout=subprocess.PIPE, stderr=subprocess.PIPE)
        combined = process.stdout + process.stderr
        (output / (name + '.log')).write_text(combined)
        (output / (name + '.stdout')).write_text(process.stdout)
        (output / (name + '.stderr')).write_text(process.stderr)
        if expected_code is not None:
            assert process.returncode == expected_code, name + '\n' + combined[-14000:]
        if expected is None:
            assert process.returncode == 0, name + '\n' + combined[-14000:]
        else:
            assert process.returncode != 0 and expected in combined, name + '\n' + combined[-14000:]
        print('External Gradle gate: ' + name + (' rejected as expected' if expected else ' passed'), flush=True)
        return process.stdout

    coverage_agent = os.environ.get('SCHELM_PLUGIN_COVERAGE_AGENT')

    def gradle(build, name, *tasks, expected=None, cache=True, offline=True, coverage=False):
        directory = checkout / build
        command = [directory / 'gradlew', '-p', directory, *tasks, *(('--offline',) if offline else ()), '--console=plain',
                   '--max-workers=2', '-Dmaven.repo.local=' + str(repository), *(('--configuration-cache',) if cache else ())]
        if not (coverage and coverage_agent):
            return run(name, command, directory, expected)

        # A single-use JVM flushes on exit. The new qualification evidence directory
        # can collect multiple instrumented invocations for the same build.
        destination = output / f'plugin-coverage-{build}.exec'
        java_agent = f'-javaagent:{coverage_agent}=destfile={destination},append=true,sessionid={name},includes=io.schelm.gradle.*'
        default_jvm_args = '-Xmx512m -XX:MaxMetaspaceSize=384m -XX:+HeapDumpOnOutOfMemoryError'
        command += ['--no-daemon', f'-Dorg.gradle.jvmargs={default_jvm_args} "{java_agent}"']
        started = time.monotonic()
        result = run(name, command, directory, expected)
        try:
            size = destination.stat().st_size if destination.is_file() else 0
        except OSError:
            size = 0
        if size:
            print(f'Published {build} coverage: {time.monotonic() - started:.2f} s, {size} bytes', flush=True)
        else:
            print(f'::warning::Missing or empty JaCoCo execution data: {destination}', flush=True)
        return result

    # The explicit public Schema plugin marker need not have been cached by
    # repository builds that apply it from the convention plugin's classpath.
    # Resolve pinned public plugins/dependencies normally in this real producer;
    # the subsequent identical Package/cache-reuse checks remain offline.
    gradle('supplier', 'supplier-publication', 'check', 'publishToMavenLocal', cache=False, offline=False, coverage=True)
    render_behavior_controls(gradle, checkout, results)
    # Render-source controls reuse the same compiled/published baseline, not a full build per negative.
    supplier = checkout / 'supplier'
    render = supplier / 'src/main/render'
    entries = ['10-supplier.render.groovy', '20-independent.render.groovy',
               'alpha/2-config.render.groovy']
    supplier_jar = supplier / 'build/libs/example-supplier-5.1.0.jar'
    with ZipFile(supplier_jar) as archive:
        for name in [*entries, 'SupplierPrefix.groovy']:
            assert archive.read('META-INF/schelm/supplier/' + name) == (render / name).read_bytes()
        assert all(name.startswith('example/supplier/') for name in archive.namelist() if name.endswith('.class'))
        assert not any(name.startswith('render/') for name in archive.namelist())
    assert len(list((supplier / 'build/schelm/validation-classes').rglob('Adhoc.class'))) == 2
    first = gradle('supplier', 'supplier-render-cache-first', 'validateRenderScripts', 'jar')
    second = gradle('supplier', 'supplier-render-cache-reuse', 'validateRenderScripts', 'jar')
    assert 'Configuration cache entry stored' in first and 'Configuration cache entry reused' in second
    assert ':validateRenderScripts UP-TO-DATE' in second
    original_entry = (render / entries[0]).read_text()
    original_helper = (render / 'SupplierPrefix.groovy').read_text()
    jar_before = digest(supplier_jar)
    (render / entries[0]).write_text(original_entry + '\n// changed original render text\n')
    changed = gradle('supplier', 'supplier-render-invalidation', 'validateRenderScripts', 'jar')
    assert 'Configuration cache entry reused' in changed and '> Task :validateRenderScripts\n' in changed
    assert digest(supplier_jar) != jar_before
    (render / entries[0]).write_text(original_entry)
    gradle('supplier', 'supplier-render-restored', 'validateRenderScripts', 'jar')
    assert digest(supplier_jar) == jar_before
    for name, text, task, expected in [
        ('syntax', original_entry + '\nif ( {\n', 'jar', 'startup failed'),
        ('import', 'import missing.render.DoesNotExist\n' + original_entry, 'publishToMavenLocal', 'unable to resolve class missing.render.DoesNotExist'),
        ('provided-reassignment', original_entry + '''
@io.schelm.renderscript.Provides String provided = 'original'
provided = 'reassigned'
''', 'jar', 'The variable [provided] is declared final but is reassigned'),
        ('required-narrowing', original_entry + '''
@io.schelm.renderscript.Requires(type = CharSequence) String narrowInput
''', 'jar', 'Required local type java.lang.String cannot accept shared contract java.lang.CharSequence'),
    ]:
        (render / entries[0]).write_text(text)
        gradle('supplier', 'supplier-render-' + name, task, expected=expected)
        assert digest(supplier_jar) == jar_before
        assert digest(repository / 'example/schelm/example-supplier/5.1.0/example-supplier-5.1.0.jar') == jar_before
    (render / entries[0]).write_text(original_entry)
    (render / 'SupplierPrefix.groovy').write_text(original_helper + '\nif ( {\n')
    gradle('supplier', 'supplier-helper-syntax', 'validateRenderScripts', expected='startup failed')
    (render / 'SupplierPrefix.groovy').write_text(original_helper)
    (render / 'undeclared.groovy').write_text("throw new AssertionError('unvalidated')\n")
    gradle('supplier', 'supplier-undeclared-text', 'jar', expected='Undeclared render sources')
    (render / 'undeclared.groovy').unlink()
    gradle('supplier', 'supplier-render-controls-restored', 'check', 'publishToMavenLocal', cache=False)
    assert digest(supplier_jar) == jar_before
    # Both source and published resource paths have one ordinary override, without an old-layout adapter.
    supplier_build = supplier / 'build.gradle'
    supplier_build_text = supplier_build.read_text()
    shutil.copytree(render, supplier / 'render-text')
    supplier_build.write_text(supplier_build_text.replace("assert sourceSets.render.groovy.srcDirs.contains(file('src/main/render'))", "assert sourceSets.render.groovy.srcDirs.contains(file('render-text'))")
                              + "\nschelmRender { sourceDirectory = layout.projectDirectory.dir('render-text'); supplierResourcePath = 'custom/render' }\n")
    # The source-model assertion runs before this final block; move it after configuration.
    assertion = "assert sourceSets.render.groovy.srcDirs.contains(file('render-text'))"
    supplier_build.write_text(supplier_build.read_text().replace(assertion, '') + '\n' + assertion + '\n')
    gradle('supplier', 'supplier-path-overrides', 'jar')
    with ZipFile(supplier_jar) as archive:
        assert archive.read('custom/render/' + entries[0]) == (render / entries[0]).read_bytes()
        assert not any(name.startswith('META-INF/schelm/supplier/') for name in archive.namelist())
    supplier_build.write_text(supplier_build_text)
    gradle('supplier', 'supplier-path-overrides-restored', 'jar')
    assert digest(supplier_jar) == jar_before
    results.append({'check': 'supplier-original-text-compile-only', 'groovy': '5.1.3', 'independentAdhocEntries': 2,
                    'entryCanariesNotExecuted': True, 'validationClassesExcluded': True,
                    'configurationCacheReused': True, 'sourceInvalidation': True,
                    'rejected': ['syntax-on-jar', 'import-on-publication', 'helper-syntax', 'undeclared-text']})

    producer_tasks = ('check', 'publishToMavenLocal', 'publishAllPublicationsToQualificationRepository')
    for build in ('operator', 'application'):
        first = gradle(build, build + '-first', *producer_tasks)
        second = gradle(build, build + '-reuse', *producer_tasks)
        assert 'Configuration cache entry stored' in first and 'Configuration cache entry reused' in second
        assert 'Qualified production ZIP preflight' in first and 'Qualified production ZIP preflight' in second
        results.append({'check': build + '-configuration-cache', 'stored': True, 'reused': True, 'tasks': producer_tasks})

    render_selection_controls(gradle, checkout, repository, results)
    render_ide_controls(gradle, checkout, results)
    custom_supplier_prefix_controls(gradle, checkout, repository, results)

    app = checkout / 'application'
    product = app / 'build/distributions/example-application-package-1.2.0.zip'
    repeated = app / 'build/package-repeat/example-application-package-1.2.0.zip'
    operator = checkout / 'operator/build/distributions/example-operator-package-3.2.0.zip'
    assert product.read_bytes() == repeated.read_bytes()
    with ZipFile(checkout / 'operator/build/libs/example-operator-2.4.0.jar') as z:
        assert z.read('META-INF/schelm/package.properties').decode() == 'id=example-ops\nversion=2.4.0\nenvironmentType=example.ops.Platform\n'
    assert not (checkout / 'operator/src/main/resources/META-INF/schelm/package.properties').exists()
    with ZipFile(product) as zipfile:
        descriptor = yaml.safe_load(zipfile.read('package.yaml'))
        bom = json.loads(zipfile.read('metadata/sbom.cdx.json'))
        jars = {
            'lib/example-application-9.0.0.jar': app / 'build/libs/example-application-9.0.0.jar',
            'lib/example-supplier-5.1.0.jar': checkout / 'supplier/build/libs/example-supplier-5.1.0.jar',
            'lib/private-leaf-5.1.0.jar': checkout / 'supplier/private-leaf/build/libs/private-leaf-5.1.0.jar',
        }
        assert set(descriptor['jars']) == set(jars)
        for location, original in jars.items():
            assert zipfile.read(location) == original.read_bytes()
        assert zipfile.read('render/SupplierPrefix.groovy') == (checkout / 'supplier/src/main/render/SupplierPrefix.groovy').read_bytes()
        for name in ('main.render.groovy', 'prefix.groovy'):
            assert zipfile.read('render/' + name) == (app / 'src/main/render' / name).read_bytes()
        assert descriptor['roots']['overrides']['schemas'] == ['example.app.Overrides.schema.json']
        assert descriptor['version'] == '1.2.0' and descriptor['provided']['operator']['version'] == '3.2.0'
        components = {c.get('purl'): c for c in bom['components'] if c.get('purl')}
        supplier = components['pkg:maven/example.schelm/example-supplier@5.1.0']
        leaf = components['pkg:maven/example.schelm/private-leaf@5.1.0']
        assert leaf['bom-ref'] in next(e for e in bom['dependencies'] if e['ref'] == supplier['bom-ref'])['dependsOn']
        provided = components['pkg:maven/example.schelm/example-operator@2.4.0']
        assert provided['isExternal'] and not provided.get('hashes')
    for build, artifact, version in [('application', 'example-application-package', '1.2.0'), ('operator', 'example-operator-package', '3.2.0')]:
        published = checkout / build / 'build/repository/example/schelm' / artifact / version / (artifact + '-' + version + '.zip')
        original = product if build == 'application' else operator
        assert published.read_bytes() == original.read_bytes()
        pom = published.with_suffix('.pom').read_text()
        assert '<dependencies>' not in pom
    results.append({'check': 'original-bytes-ownership-bom-publication-repeat', 'applicationSha256': digest(product), 'operatorSha256': digest(operator), 'privateJars': sorted(jars)})

    # The ordinary published thin API must expose public Schema/Builder types
    # through normal Java compile metadata, without direct dependency masking.
    consumer = checkout / 'thin-consumer'
    (consumer / 'src/main/java/consumer').mkdir(parents=True)
    (consumer / 'settings.gradle').write_text((app / 'settings.gradle').read_text().replace("'example-application'", "'thin-consumer'"))
    (consumer / 'build.gradle').write_text("plugins { id 'java' }\njava { toolchain { languageVersion = JavaLanguageVersion.of(21) } }\ndependencies { implementation 'example.schelm:example-application:9.0.0' }\n")
    (consumer / 'src/main/java/consumer/Contract.java').write_text("""package consumer;
import example.app.ServiceApplication;
import example.app.ServiceApplication_DSL;
import example.ops.Platform;
import example.supplier.Settings;
public final class Contract {
    public Settings settings(ServiceApplication application) { return application.getSettings(); }
    public Platform environment(ServiceApplication application) { return application.getEnvironment(); }
    public Class<?> builder() { return ServiceApplication_DSL.Builder.class; }
}
""")
    run('thin-java-consumer', [app / 'gradlew', '-p', consumer, 'check', '--offline', '--configuration-cache',
                               '-Dmaven.repo.local=' + str(repository)], consumer)
    results.append({'check': 'published-thin-schema-java-consumer', 'publicSchemaAndBuilderTypes': True, 'directDependencies': ['example.schelm:example-application:9.0.0']})

    gitops = checkout / 'gitops'
    (gitops / 'packages').mkdir()
    shutil.copy2(product, gitops / 'packages' / product.name)
    shutil.copy2(operator, gitops / 'packages' / operator.name)
    run('cli-resolve', [java, '-jar', cli, 'resolve', gitops])
    rendered = run('cli-render', [java, '-jar', cli, 'render', gitops, '--environment', 'test'])
    resource = yaml.safe_load(rendered)
    assert {k: v for k, v in resource['data'].items() if k != 'application.yaml'} == {
        'image': 'example.invalid/service:42', 'region': 'west',
        'message': 'external-producer/supplier/private-leaf', 'label': 'example'}
    # ConfigMap data remains text; reparse only the named Spring configuration subtree.
    from decimal import Decimal
    class ExactLoader(yaml.SafeLoader):
        pass
    ExactLoader.add_constructor('tag:yaml.org,2002:float', lambda loader, node: Decimal(loader.construct_scalar(node)))
    spring_text = resource['data']['application.yaml']
    assert isinstance(spring_text, str) and '\n' in spring_text
    spring = yaml.load(spring_text, Loader=ExactLoader)
    authored = yaml.load((gitops / 'models/application.yaml').read_text(), Loader=ExactLoader)['settings']['springConfig']
    def exact_tree(actual, expected):
        assert type(actual) is type(expected), (actual, expected)
        if isinstance(expected, dict):
            assert list(actual) == list(expected)
            for key in expected:
                exact_tree(actual[key], expected[key])
        elif isinstance(expected, list):
            assert len(actual) == len(expected)
            for item, wanted in zip(actual, expected):
                exact_tree(item, wanted)
        else:
            assert actual == expected
    exact_tree(spring, authored)
    assert spring['feature']['enabled'] is False and type(spring['feature']['retries']) is int
    assert type(spring['numericLooking']) is str and spring['numericLooking'] == '8080'
    assert spring['preciseDecimal'] == Decimal('0.12345678901234567890123456789')
    assert spring['beyondLong'] == 123456789012345678901234567890
    assert type(spring['preciseDecimal']) is Decimal
    assert all(type(value) is int for value in (spring['server']['port'], spring['endpoints'][0]['weight'],
                                               spring['largeInteger'], spring['beyondLong']))
    assert spring['literal.dotted.key'] == 'keep this key' and spring['nestedNull'] is None
    assert spring['emptyMap'] == {} and spring['emptyList'] == []
    assert spring['multiline'] == 'line one\nline two\n'
    (output / 'spring-application.yaml').write_text(spring_text)
    results.append({'check': 'native-raw-data-supplier-package-cli-spring-subtree',
                    'configMapValueIsText': True, 'exactNumbers': True, 'literalKeysAndOrder': True})
    assert rendered == run('cli-replay', [java, '-jar', cli, 'render', gitops, '--environment', 'test'])
    run('cli-directory', [java, '-jar', cli, 'render', gitops, '--environment', 'test', '--output', output / 'rendered'])
    assert yaml.safe_load((output / 'rendered/application.yaml').read_text()) == resource
    run('cli-schemas', [java, '-jar', cli, 'schemas', gitops])
    exported = gitops / 'schemas'
    assert all((exported / name).is_file() for name in ['example.app.ServiceApplication.schema.json', 'example.app.Overrides.schema.json',
                                                       'example.ops.Platform.schema.json', 'example.ops.Platform.builder-body.schema.json'])
    assert not (exported / 'example.supplier.Settings.schema.json').exists()
    # The Application's generated schema projects the independently compiled Supplier declaration.
    import jsonschema
    application_schema = json.loads((exported / 'example.app.ServiceApplication.schema.json').read_text())
    validator = jsonschema.Draft202012Validator(application_schema)
    document = yaml.safe_load((gitops / 'models/application.yaml').read_text())
    validator.validate(document)
    for value in (None, [], 'flat-string'):
        invalid = {**document, 'settings': {**document['settings'], 'springConfig': value}}
        assert list(validator.iter_errors(invalid))
    model_file = gitops / 'models/application.yaml'
    original_model = model_file.read_text()
    finished = {str(p.relative_to(output / 'rendered')): digest(p) for p in (output / 'rendered').rglob('*') if p.is_file()}
    try:
        # Reuse the same verified immutable products for payload/lifecycle negatives.
        for name, body in [('raw-null', 'version: workload-42\nsettings:\n  image: example.invalid/service:42\n  springConfig: null\n'),
                           ('raw-list', 'version: workload-42\nsettings:\n  image: example.invalid/service:42\n  springConfig: []\n'),
                           ('lifecycle-image', 'version: workload-42\nsettings:\n  springConfig: {}\n')]:
            model_file.write_text(body)
            rejected = run('cli-' + name, [java, '-jar', cli, 'render', gitops, '--environment', 'test',
                                          '--output', output / 'rendered'], expected='Cannot complete APPLICATION_MODEL', expected_code=5)
            diagnostic = (output / ('cli-' + name + '.stderr')).read_text()
            assert rejected == '' and diagnostic
            if name == 'lifecycle-image':
                assert '#image' in diagnostic
            assert {str(p.relative_to(output / 'rendered')): digest(p) for p in (output / 'rendered').rglob('*') if p.is_file()} == finished
    finally:
        model_file.write_text(original_model)
    assert rendered == run('cli-raw-controls-restored', [java, '-jar', cli, 'render', gitops, '--environment', 'test'])
    results.append({'check': 'published-raw-schema-and-cli-rejection', 'schemaPositive': 1, 'schemaNegatives': 3,
                    'payloadAndLifecycleNoPartialOutput': True, 'completeOutputPreserved': True})
    results.append({'check': 'normal-cli-resolve-render-replay-directory-schemas', 'typedOverride': 'west', 'privateSupplierSchemaExported': False})
    shared_order_controls(gradle, run, java, cli, checkout, repository, operator, output, results)
    inherited_target_control(gradle, run, java, cli, checkout, repository, operator, output, results)

    main_entry = app / 'src/main/render/main.render.groovy'
    original_main = main_entry.read_text()
    product_before = digest(product)
    main_entry.write_text(original_main + '\nif ( {\n')
    gradle('application', 'application-invalid-render-assembly', 'packageZip', expected='startup failed')
    assert digest(product) == product_before
    main_entry.write_text(original_main)
    gradle('application', 'application-render-assembly-restored', 'packageZip')
    assert digest(product) == product_before
    with ZipFile(app / 'build/libs/example-application-9.0.0.jar') as archive:
        assert not any('SupplierPrefix' in name or name.startswith('render/') for name in archive.namelist())
    with ZipFile(product) as archive:
        assert not any(name.endswith('.class') for name in archive.namelist())
    results.append({'check': 'application-render-compile-gates-package-assembly', 'invalidTextRejected': True,
                    'previousProductPreserved': True, 'validationClassesExcluded': True})

    # Same configuration, changed source input: cache reuse must still recompile/repackage.
    schema_source = app / 'src/main/groovy/example/app/ServiceApplication.groovy'
    original_source = schema_source.read_text()
    before = digest(product)
    schema_source.write_text(original_source.replace("String label = 'example'", "String label = 'changed'"))
    log = gradle('application', 'source-input-change', *producer_tasks)
    assert 'Configuration cache entry reused' in log and '> Task :compileGroovy\n' in log
    assert digest(product) != before
    schema_source.write_text(original_source)
    gradle('application', 'source-input-restored', *producer_tasks)
    assert digest(product) == before

    # Changed private dependency JAR bytes at the same selected path are real task inputs.
    leaf_source = checkout / 'supplier/private-leaf/src/main/java/example/privateapi/PrivateMessage.java'
    original_leaf_source = leaf_source.read_text()
    original_leaf_jar = (repository / 'example/schelm/private-leaf/5.1.0/private-leaf-5.1.0.jar').read_bytes()
    leaf_source.write_text(original_leaf_source.replace('return "private-leaf"', 'return "changed-private-leaf"'))
    gradle('supplier', 'private-jar-publication-change', ':private-leaf:publishToMavenLocal', cache=False)
    changed_leaf_jar = (repository / 'example/schelm/private-leaf/5.1.0/private-leaf-5.1.0.jar').read_bytes()
    assert changed_leaf_jar != original_leaf_jar
    log = gradle('application', 'private-jar-input-change', *producer_tasks)
    with ZipFile(product) as z:
        assert z.read('lib/private-leaf-5.1.0.jar') == changed_leaf_jar
    assert '> Task :writePackageSbom\n' in log and digest(product) != before
    leaf_source.write_text(original_leaf_source)
    gradle('supplier', 'private-jar-publication-restored', ':private-leaf:publishToMavenLocal', cache=False)
    gradle('application', 'private-jar-input-restored', *producer_tasks)
    assert digest(product) == before

    # Same configuration, changed authoritative text: no stale archive/BOM on cache reuse.
    text = app / 'src/main/render/prefix.groovy'
    original_text = text.read_text()
    text.write_text(original_text + '\n// changed authoritative helper text\n')
    log = gradle('application', 'text-input-change', *producer_tasks)
    assert 'Configuration cache entry reused' in log and '> Task :writePackageSbom\n' in log
    with ZipFile(product) as z:
        assert z.read('render/prefix.groovy') == text.read_bytes()
    assert digest(product) != before
    text.write_text(original_text)
    gradle('application', 'text-input-restored', *producer_tasks)
    assert digest(product) == before

    # Same POM path, changed public metadata: the tracked POM content must invalidate the BOM.
    pom = repository / 'example/schelm/example-supplier/5.1.0/example-supplier-5.1.0.pom'
    original_pom = pom.read_text()
    pom.write_text(original_pom.replace('</project>', '<url>https://example.invalid/supplier</url></project>'))
    log = gradle('application', 'pom-metadata-change', *producer_tasks)
    with ZipFile(product) as z:
        changed = json.loads(z.read('metadata/sbom.cdx.json'))
        supplier = next(c for c in changed['components'] if c.get('purl') == 'pkg:maven/example.schelm/example-supplier@5.1.0')
        assert {'type': 'website', 'url': 'https://example.invalid/supplier'} in supplier['externalReferences']
    assert '> Task :writePackageSbom\n' in log
    pom.write_text(original_pom)
    gradle('application', 'pom-metadata-restored', *producer_tasks)
    assert digest(product) == before

    log = gradle('application', 'package-version-invalidation', *producer_tasks, '-PpackageVersion=1.2.1')
    assert 'Configuration cache entry reused' not in log
    with ZipFile(app / 'build/distributions/example-application-package-1.2.1.zip') as z:
        assert yaml.safe_load(z.read('package.yaml'))['version'] == '1.2.1'
        assert all(z.read(name) == original.read_bytes() for name, original in jars.items())
    gradle('application', 'package-version-restored', *producer_tasks)
    results.append({'check': 'source-text-pom-inputs-and-package-version-invalidation', 'restoredProductSha256': digest(product)})

    # Select a genuinely different published dependency graph; no invented artifact edges.
    gradle('supplier', 'alternate-graph-publication', 'publishToMavenLocal', '-PsupplierVersion=5.1.1', cache=False)
    log = gradle('application', 'dependency-graph-change', *producer_tasks, '-PsupplierVersion=5.1.1')
    assert 'Configuration cache entry reused' not in log
    with ZipFile(product) as z:
        changed_descriptor = yaml.safe_load(z.read('package.yaml'))
        assert set(changed_descriptor['jars']) == {'lib/example-application-9.0.0.jar', 'lib/example-supplier-5.1.1.jar', 'lib/private-leaf-5.1.1.jar'}
        changed_bom = json.loads(z.read('metadata/sbom.cdx.json'))
        supplier_component = next(c for c in changed_bom['components'] if c.get('purl') == 'pkg:maven/example.schelm/example-supplier@5.1.1')
        leaf_component = next(c for c in changed_bom['components'] if c.get('purl') == 'pkg:maven/example.schelm/private-leaf@5.1.1')
        assert leaf_component['bom-ref'] in next(e for e in changed_bom['dependencies'] if e['ref'] == supplier_component['bom-ref'])['dependsOn']
    gradle('application', 'dependency-graph-restored', *producer_tasks)
    assert digest(product) == before
    results.append({'check': 'private-jar-bytes-and-real-dependency-graph-change', 'passed': True})

    local_target_libraries_control(gradle, run, java, cli, checkout, repository, operator, output, results)

    build_file = app / 'build.gradle'
    original_build = build_file.read_text()
    build_file.write_text(original_build + "\nklumSchema.jsonSchema.bodyRootTypes.add('example.app.ServiceApplication')\n")
    gradle('application', 'generated-body-schema-change', *producer_tasks)
    with ZipFile(product) as z:
        declaration = yaml.safe_load(z.read('package.yaml'))['roots']['application']
        assert declaration['schemas'] == ['example.app.ServiceApplication.schema.json', 'example.app.ServiceApplication.builder-body.schema.json']
    build_file.write_text(original_build)
    gradle('application', 'generated-body-schema-restored', *producer_tasks)
    assert digest(product) == before

    # Independently published compile libraries retain explicit Operator contract validation.
    operator_jar = repository / 'example/schelm/example-operator/2.4.0/example-operator-2.4.0.jar'
    original_operator_jar = operator_jar.read_bytes()
    with ZipFile(operator_jar) as z:
        operator_entries = [(entry, z.read(entry.filename)) for entry in z.infolist()]
    with ZipFile(operator_jar, 'w', ZIP_DEFLATED) as z:
        for entry, content in operator_entries:
            z.writestr(entry, content.replace(b'id=example-ops', b'id=wrong-ops') if entry.filename == 'META-INF/schelm/package.properties' else content)
    gradle('application', 'independent-operator-contract', 'verifyPackageAssembly', expected='Provided Operator id differs')
    with ZipFile(operator_jar, 'w', ZIP_DEFLATED) as z:
        for entry, content in operator_entries:
            z.writestr(entry, content.replace(b'environmentType=example.ops.Platform', b'environmentType=missing.Platform') if entry.filename == 'META-INF/schelm/package.properties' else content)
    gradle('application', 'independent-operator-type', 'verifyPackageAssembly', expected='Provided Operator environmentType is missing')
    with ZipFile(operator_jar, 'w', ZIP_DEFLATED) as z:
        for entry, content in operator_entries:
            z.writestr(entry, content.replace(b'environmentType=example.ops.Platform', b'environmentType=wrong.Platform') if entry.filename == 'META-INF/schelm/package.properties' else content)
        z.writestr('wrong/Platform.class/', b'')
    gradle('application', 'independent-operator-directory-type', 'verifyPackageAssembly', expected='Provided Operator environmentType is missing')
    operator_jar.write_bytes(original_operator_jar)
    gradle('application', 'independent-operator-restored', 'verifyPackageAssembly')
    results.append({'check': 'generated-schema-change-and-independent-operator-contract', 'passed': True})

    negatives = {
        'wrong-owner': ("\nconfigurations.applicationOwner.dependencies.clear()\ndependencies { applicationOwner 'example.schelm:example-supplier:5.1.0' }\n", 'Missing applicationType in its declared applicationJar'),
        'missing-schema': ("\nschelmPackage.descriptor.get().roots.overrides.schemas = ['missing.schema.json']\n", 'Missing declared schema in its owning JAR'),
        'wrong-operator': ("\nschelmPackage.descriptor.get().provided.operator.id = 'wrong'\n", 'Provided Operator id differs'),
    }
    for name, (change, expected) in negatives.items():
        build_file.write_text(original_build + change)
        mutation = ('-PfixtureDependencyMutation',) if name == 'wrong-owner' else ()
        gradle('application', name, 'verifyPackageAssembly', *mutation, expected=expected)
    build_file.write_text(original_build)
    gradle('application', 'restore-valid-product', 'verifyPackageAssembly')

    # Independently corrupt both repeat archives, preserving equal ZIPs, so the real BOM gate decides.
    original_zip = product.read_bytes()
    with ZipFile(product) as z:
        members = [(entry, z.read(entry.filename)) for entry in z.infolist() if not entry.is_dir()]
    bad_bom = json.loads(next(content for entry, content in members if entry.filename == 'metadata/sbom.cdx.json'))
    next(c for c in bad_bom['components'] if c.get('hashes'))['hashes'][0]['content'] = '0' * 64
    with ZipFile(product, 'w', ZIP_DEFLATED) as z:
        for entry, content in members:
            z.writestr(entry, json.dumps(bad_bom).encode() if entry.filename == 'metadata/sbom.cdx.json' else content)
    repeated.write_bytes(product.read_bytes())
    gradle('application', 'stale-bom', 'verifyPackageAssembly', '-x', 'packageZip', '-x', 'repeatPackageZip', expected='BOM hash differs')
    product.write_bytes(original_zip)
    repeated.write_bytes(original_zip)
    results.append({'check': 'negative-owner-resource-operator-bom', 'rejected': [*negatives, 'stale-bom']})

    operator_build = checkout / 'operator/build.gradle'
    original_operator_build = operator_build.read_text()
    operator_build.write_text(original_operator_build + "\nschelmPackage.artifactId = 'example-operator'\nschelmPackage.packageVersion = '2.4.0'\n")
    gradle('operator', 'publication-collision', 'help', expected='must use different Maven coordinates')
    operator_build.write_text(original_operator_build + "\ngroup = 'example.classifier'\npublishing.publications.remove(publishing.publications.mavenJava)\npublishing.publications { classified(MavenPublication) { artifactId = 'example-operator'; artifact(tasks.named('jar')) { classifier = 'compiled' } } }\n")
    gradle('operator', 'publication-classifier', 'verifyPackageAssembly', 'publishToMavenLocal')
    with ZipFile(operator) as z:
        own = next(c for c in json.loads(z.read('metadata/sbom.cdx.json'))['components'] if c.get('purl', '').startswith('pkg:maven/example.classifier/'))
        assert own['purl'] == 'pkg:maven/example.classifier/example-operator@2.4.0?classifier=compiled'
        assert z.read('lib/example-operator-2.4.0.jar') == (repository / 'example/classifier/example-operator/2.4.0/example-operator-2.4.0-compiled.jar').read_bytes()
    operator_build.write_text(original_operator_build)
    gradle('operator', 'restore-operator', 'verifyPackageAssembly')

    # Thin metadata follows the actual publication identity when it differs from project/version and outer release.
    operator_build.write_text(original_operator_build + "\npublishing.publications.mavenJava.version = '2.4.1'\n")
    gradle('operator', 'thin-publication-version', 'verifyPackageAssembly')
    with ZipFile(operator) as z:
        own = next(c for c in json.loads(z.read('metadata/sbom.cdx.json'))['components'] if c.get('purl') == 'pkg:maven/example.schelm/example-operator@2.4.1')
        assert own['version'] == '2.4.1' and yaml.safe_load(z.read('package.yaml'))['version'] == '3.2.0'
    with ZipFile(checkout / 'operator/build/libs/example-operator-2.4.0.jar') as z:
        assert 'version=2.4.1\n' in z.read('META-INF/schelm/package.properties').decode()
    operator_build.write_text(original_operator_build)
    gradle('operator', 'restore-thin-publication-version', 'verifyPackageAssembly')
    results.append({'check': 'thin-publication-version-independent-of-project-and-package', 'projectVersion': '2.4.0',
                    'compilePublicationVersion': '2.4.1', 'outerPackageVersion': '3.2.0'})

    # Applying the plugin for help requires neither Package inputs nor any producer dependency resolution.
    help_build = checkout / 'help'
    help_build.mkdir()
    shutil.copy2(checkout / 'operator/settings.gradle', help_build / 'settings.gradle')
    (help_build / 'build.gradle').write_text("plugins { id 'java'; id 'io.schelm.package' version \"${schelmEngineVersion}\" }\nconfigurations.configureEach { incoming.beforeResolve { throw new GradleException('Unexpected producer resolution during help') } }\n")
    run('lazy-help', [checkout / 'operator/gradlew', '-p', help_build, 'help', '--offline', '--configuration-cache', '-Dmaven.repo.local=' + str(repository)])
    results.append({'check': 'publication-collision-classifier-and-lazy-help', 'passed': True})
    (output / 'results.json').write_text(json.dumps(results, indent=2) + '\n')
    print('Published Gradle plugin / external producer qualification passed: ' + str(output), flush=True)


if __name__ == '__main__':
    main()
