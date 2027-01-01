// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli

import groovy.json.JsonSlurper
import groovy.yaml.YamlSlurper
import spock.lang.Issue
import spock.lang.See
import spock.lang.Specification
import spock.lang.Tag
import spock.lang.TempDir

import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

@Tag('documentary')
@See('https://github.com/schelm-io/schelm/blob/main/docs/adopter-journey/gitops-repositories.md#admit-and-promote-a-local-release')
@Issue(['https://github.com/schelm-io/schelm/issues/148', 'https://github.com/schelm-io/schelm/issues/149',
        'https://github.com/schelm-io/schelm/issues/109'])
class RecordsReleaseJourneySpec extends Specification {
    private static final String VERSION = '0.1.0-SNAPSHOT'
    private static final List<String> MEMBERS = ['records-api', 'records-store']

    @TempDir Path checkout

    def 'Records renders and publishes the complete local release'() {
        given: 'a cold Records checkout with separately published Application and Operations Packages'
        Path fixture = Path.of(System.getProperty('schelm.cli.fixtures'), 'records')
        Files.walk(fixture).withCloseable { paths ->
            paths.forEach { source ->
                Path target = checkout.resolve(fixture.relativize(source))
                if (Files.isDirectory(source)) Files.createDirectories(target)
                else Files.copy(source, target)
            }
        }

        when: 'Operations validates its own stage and Test admits the entire Records release'
        run('resolve', '--operations', 'platform', '-s', 'test')
        run('ops', 'validate', '--operations', 'platform', '--stage', 'test')
        String testResolve = run('resolve', '--release', 'records', '-s', 'test').err
        def test = MEMBERS.collectEntries { [(it): inspect(it, 'test')] }

        then:
        testResolve.contains("Verified release records:${VERSION} with 2 members")
        !Files.exists(checkout.resolve('locks'))
        MEMBERS.every { member ->
            Map scope = test[member]
            scope.release.selectedMember == member && scope.release.admittedMembers == MEMBERS &&
                scope.release.selection == 'releases/records.yaml' && scope.release.versionPointer == '/version' &&
                scope.application.id == member && scope.application.version == VERSION &&
                scope.application.archiveSha256 == digest(member) && scope.operations.id == 'reference-ops' &&
                [scope.application, scope.operations].every { it.proof == [source: 'verified-local-selection', lockPath: null] }
        }

        when: 'the Test group publishes both bundles from one checked render'
        def testRender = run('render', '--release', 'records', '-s', 'test')
        Path testOutput = checkout.resolve('published/releases/records/test')
        Map testBundles = bundles(testOutput)

        then:
        testRender.out.empty
        testRender.err.contains("Rendering release 'records', stage 'test'")
        testRender.err.contains("Published 2 artifacts for release 'records', stage 'test'")
        configMaps(testBundles, 'test')

        when: 'the editor uses API as a release member and Preview as an independent deployment of the same Package'
        run('schemas', '--deployment', 'records-api', '-s', 'test')
        run('resolve', '--deployment', 'records-preview', '-s', 'test')
        run('schemas', '--deployment', 'records-preview', '-s', 'test')
        def preview = new YamlSlurper().parseText(run('render', '--deployment', 'records-preview', '-s', 'test').out)
        Map apiFiles = associations('records-api')
        Map previewFiles = associations('records-preview')

        then:
        apiFiles['workloads/api/deployment.yaml'] == 'io.schelm.cli.GitOpsDescriptor.grouped.schema.json'
        apiFiles['releases/records.yaml'] == 'io.schelm.cli.GitOpsRelease.schema.json'
        apiFiles['workloads/api/application.yaml'] == 'example.records.RecordsApplication.authored-input.schema.json'
        previewFiles['workloads/preview/deployment.yaml'] == 'io.schelm.cli.GitOpsDescriptor.schema.json'
        previewFiles['workloads/preview/application.yaml'] == 'example.records.RecordsApplication.schema.json'
        !previewFiles.containsKey('releases/records.yaml')
        inspect('records-preview', 'test').application.archiveSha256 == test['records-api'].application.archiveSha256
        preview.metadata.name == 'records-preview'
        preview.data.zone == 'records-test'
        bundles(testOutput) == testBundles

        when: 'Prod establishes its Operations pin and then its complete Application release pin'
        run('resolve', '--operations', 'platform', '-s', 'prod', '--write-lock')
        Path operatorPin = checkout.resolve('locks/prod/operations/platform.lock')
        byte[] reviewedOperator = Files.readAllBytes(operatorPin)
        run('resolve', '--release', 'records', '-s', 'prod', '--write-lock')
        def prod = MEMBERS.collectEntries { [(it): inspect(it, 'prod')] }
        def prodRender = run('render', '--release', 'records', '-s', 'prod')
        Properties pin = new Properties()
        Files.newInputStream(checkout.resolve('locks/prod/releases/records.lock')).withCloseable { pin.load(it) }

        then:
        Files.readAllBytes(operatorPin) == reviewedOperator
        !Files.exists(checkout.resolve('locks/prod/deployments'))
        MEMBERS.every { member ->
            Map application = prod[member].application
            application.subMap(['id', 'version', 'archiveSha256', 'descriptorSha256']) ==
                test[member].application.subMap(['id', 'version', 'archiveSha256', 'descriptorSha256']) &&
                application.proof == [source: 'verified-lock', lockPath: 'locks/prod/releases/records.lock'] &&
                prod[member].operations.proof == [source: 'verified-lock', lockPath: 'locks/prod/operations/platform.lock'] &&
                pin.getProperty("members.${member}.id") == member &&
                pin.getProperty("members.${member}.sha256") == application.archiveSha256
        }
        pin.stringPropertyNames().findAll { it.endsWith('.id') }.toSet() == MEMBERS.collect { "members.${it}.id".toString() }.toSet()
        prodRender.out.empty
        configMaps(bundles(checkout.resolve('published/releases/records/prod')), 'prod')
        bundles(testOutput) == testBundles

        when: 'Store renders the same Kubernetes identity as API'
        Path storeModel = checkout.resolve('workloads/store/application.yaml')
        Files.writeString(storeModel, Files.readString(storeModel).replace('serviceName: records-store', 'serviceName: records-api'))
        def rejected = runExpecting(10, 'render', '--release', 'records', '-s', 'test')

        then:
        rejected.out.empty
        rejected.err.contains('DUPLICATE_RESOURCE')
        MEMBERS.every { rejected.err.contains("${it}/application.yaml") }
        bundles(testOutput) == testBundles
    }

    private static Map bundles(Path directory) {
        Files.walk(directory).withCloseable { paths ->
            paths.filter { Files.isRegularFile(it) }.toList().collectEntries {
                [(directory.relativize(it).toString()): Files.readAllBytes(it).toList()]
            }
        }
    }

    private static boolean configMaps(Map bundles, String stage) {
        assert bundles.keySet() == MEMBERS.collect { "${it}/application.yaml".toString() }.toSet()
        MEMBERS.each { member ->
            def doc = new YamlSlurper().parseText(new String(bundles["${member}/application.yaml"] as byte[], 'UTF-8'))
            assert doc.apiVersion == 'v1' && doc.kind == 'ConfigMap'
            assert doc.metadata.name == member && !doc.metadata.containsKey('namespace')
            assert doc.data == [applicationVersion: VERSION, connectorVersion: '3.2.0', zone: "records-${stage}".toString()]
            Map expected = ['schelm.io/deployment-id': member, 'schelm.io/managed-by': 'schelm',
                            'schelm.io/package': member, 'schelm.io/package-version': VERSION,
                            'schelm.io/environment': stage]
            assert doc.metadata.annotations.subMap(expected.keySet()) == expected
        }
        true
    }

    private Map associations(String member) {
        new YamlSlurper().parse(checkout.resolve("schemas/test/deployments/${member}/associations.yaml").toFile()).files
    }

    private Map inspect(String member, String stage) {
        def result = run('ops', 'inspect', '--deployment', member, '-s', stage, '--format', 'json')
        new JsonSlurper().parseText(result.out).scope
    }

    private String digest(String member) {
        byte[] archive = Files.readAllBytes(checkout.resolve("packages/${member}-package-${VERSION}.zip"))
        HexFormat.of().formatHex(MessageDigest.getInstance('SHA-256').digest(archive))
    }

    private Map run(String... args) {
        runExpecting(0, args)
    }

    private Map runExpecting(int status, String... args) {
        Path stdout = checkout.resolve('stdout.txt')
        Path stderr = checkout.resolve('stderr.txt')
        def process = new ProcessBuilder(JourneyJava.command() + ['-jar', System.getProperty('schelm.cli.jar')] +
                args.toList() + ['--checkout', checkout.toString()]).directory(checkout.toFile())
                .redirectOutput(stdout.toFile()).redirectError(stderr.toFile()).start()
        try {
            assert process.waitFor(45, TimeUnit.SECONDS): "CLI did not exit: ${args.toList()}"
            String error = Files.readString(stderr)
            assert process.exitValue() == status: "${args.toList()}\n${error}\n${Files.readString(stdout)}"
            [out: Files.readString(stdout), err: error]
        } finally {
            if (process.alive) process.destroyForcibly()
        }
    }
}
