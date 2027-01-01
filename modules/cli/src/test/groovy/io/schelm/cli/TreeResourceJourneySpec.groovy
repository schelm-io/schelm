// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli

import groovy.yaml.YamlBuilder
import groovy.yaml.YamlSlurper
import spock.lang.Shared
import spock.lang.Specification
import spock.lang.TempDir
import java.nio.file.*
import java.util.concurrent.TimeUnit
import java.util.zip.*

/** A resource written as a tree, with its scope stated by the Script, through a finished Package and the actual CLI. */
class TreeResourceJourneySpec extends Specification {
    private static final String PACKAGE = 'packages/sync-service-package-0.1.0-SNAPSHOT.zip'
    private static final String EXTERNAL_SECRET = '''
import io.schelm.targets.TargetResource.Scope

// ExternalSecret is namespaced: https://github.com/external-secrets/external-secrets/blob/main/config/crds/bases/external-secrets.io_externalsecrets.yaml
render(Scope.NAMESPACED) {
    put 'apiVersion', 'external-secrets.io/v1'
    put 'kind', 'ExternalSecret'
    nest('metadata') {
        put 'name', 'sample'
        put 'namespace', 'sample-namespace'
        nest('annotations') { put 'argocd.argoproj.io/sync-wave', '-1' }
    }
    nest('spec') {
        put 'refreshInterval', '1h'
        nest('secretStoreRef') { put 'kind', 'ClusterSecretStore'; put 'name', 'sample-store' }
        put 'data', [[secretKey: 'password', remoteRef: [key: 'sample/password']]]
    }
}
'''
    @Shared @TempDir Path fixture
    @Shared Path plain
    @Shared Path prepared
    @TempDir Path temporary

    void setupSpec() {
        plain = fixture.resolve('plain')
        ResolvedFixture.copyTree(Path.of(System.getProperty('schelm.cli.fixtures'), 'sync-service'), plain)
        prepared = fixture.resolve('prepared')
        ResolvedFixture.copyTree(plain, prepared)
        publish(prepared, ['20-external-secret.render.groovy': EXTERNAL_SECRET])
    }

    def 'the resource is rendered beside typed resources, keeps its literal key and receives ownership'() {
        given:
        Path baseline = temporary.resolve('baseline')
        assert render(plain, baseline).status == 0
        Path output = temporary.resolve('output')

        when:
        def result = render(prepared, output)

        then:
        assert result.status == 0 : result.err
        def rendered = documents(Files.readString(output.resolve('application.yaml')))
        def secret = rendered.find { it.kind == 'ExternalSecret' }
        secret.apiVersion == 'external-secrets.io/v1'
        secret.metadata.annotations['argocd.argoproj.io/sync-wave'] == '-1'
        secret.metadata.annotations['schelm.io/managed-by'] == 'schelm'
        secret.spec.data[0].remoteRef.key == 'sample/password'
        rendered.findAll { it.kind != 'ExternalSecret' } == documents(Files.readString(baseline.resolve('application.yaml')))
    }

    def 'a duplicate identity and a conflicting scope fail and leave the previous output untouched'() {
        given:
        Path checkout = temporary.resolve('checkout')
        ResolvedFixture.copyTree(prepared, checkout)
        Path output = temporary.resolve('output')
        assert render(checkout, output).status == 0
        byte[] previous = Files.readAllBytes(output.resolve('application.yaml'))
        publish(checkout, ['20-external-secret.render.groovy': EXTERNAL_SECRET,
                           '21-second.render.groovy': second])

        when:
        def result = render(checkout, output)

        then:
        result.status != 0
        expected.every { result.err.contains(it) }
        Files.readAllBytes(output.resolve('application.yaml')) == previous

        where:
        second                                                                | expected
        EXTERNAL_SECRET                                                       | ['DUPLICATE_RESOURCE']
        EXTERNAL_SECRET.replace('Scope.NAMESPACED', 'Scope.CLUSTER')          | ['phase=BACKEND',
            'Conflicting resource scopes for external-secrets.io/ExternalSecret']
    }

    def 'a Package whose Scripts write only a tree resource renders it through the same path'() {
        given:
        Path checkout = temporary.resolve('generic')
        ResolvedFixture.copyTree(plain, checkout)
        // The descriptor still has to declare targets; no typed target is used by the selected Scripts.
        publish(checkout, ['20-external-secret.render.groovy': EXTERNAL_SECRET], ['20-external-secret.render.groovy'])
        Path output = temporary.resolve('generic-output')

        when:
        def result = render(checkout, output)

        then:
        assert result.status == 0 : result.err
        def rendered = documents(Files.readString(output.resolve('application.yaml')))
        rendered*.kind == ['ExternalSecret']
        rendered[0].metadata.annotations['argocd.argoproj.io/sync-wave'] == '-1'
        rendered[0].metadata.annotations['schelm.io/managed-by'] == 'schelm'
    }

    private static void publish(Path checkout, Map<String, String> scripts, List<String> only = null) {
        Path product = checkout.resolve(PACKAGE)
        Map<String, byte[]> contents = archive(product)
        Map descriptor = new YamlSlurper().parseText(new String(contents['package.yaml'], 'UTF-8'))
        List<String> entries = descriptor.scripts.entries.collect { it.toString() }
        scripts.each { name, text ->
            if (!(name in entries)) entries << name
            contents['render/' + name] = text.getBytes('UTF-8')
        }
        descriptor.scripts.entries = only ?: entries
        // Unselected Scripts must leave the archive too; membership has to match the descriptor.
        if (only) contents.keySet().removeIf { it.startsWith('render/') && it.endsWith('.render.groovy') && !(it - 'render/' in only) }
        def builder = new YamlBuilder()
        builder.call(descriptor)
        contents['package.yaml'] = builder.toString().getBytes('UTF-8')
        new ZipOutputStream(Files.newOutputStream(product)).withCloseable { zip ->
            contents.each { name, bytes -> zip.putNextEntry(new ZipEntry(name)); zip.write(bytes); zip.closeEntry() }
        }
        Files.deleteIfExists(checkout.resolve('locks/test/deployments/neutral-sync-service.lock'))
        def resolved = invoke(checkout.parent, ['resolve', checkout.toString(), '-s', 'test', '--write-lock', '--stacktrace'])
        assert resolved.status == 0 : resolved.err
    }

    private Map render(Path checkout, Path output) {
        invoke(temporary, ['render', checkout.toString(), '-s', 'test', '-o', output.toString(), '--stacktrace'])
    }
    private static List documents(String text) { text.split('(?m)^---$').findAll { !it.isBlank() }.collect { new YamlSlurper().parseText(it) } }
    private static Map<String, byte[]> archive(Path path) {
        new ZipFile(path.toFile()).withCloseable { zip -> zip.entries().toList().findAll { !it.directory }.collectEntries { [(it.name): zip.getInputStream(it).bytes] } }
    }
    private static Map invoke(Path cwd, List<String> args) {
        Path out = Files.createTempFile(cwd, 'stdout', '.txt'), err = Files.createTempFile(cwd, 'stderr', '.txt')
        def process = new ProcessBuilder([System.getProperty('schelm.cli.java'), '-XX:TieredStopAtLevel=1', '-jar', System.getProperty('schelm.cli.jar')] + args)
            .directory(cwd.toFile()).redirectOutput(out.toFile()).redirectError(err.toFile()).start()
        process.outputStream.close()
        assert process.waitFor(90, TimeUnit.SECONDS)
        [status: process.exitValue(), out: Files.readString(out), err: Files.readString(err)]
    }
}
