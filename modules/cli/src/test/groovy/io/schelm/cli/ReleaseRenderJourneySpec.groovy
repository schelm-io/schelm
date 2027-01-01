// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli

import groovy.yaml.YamlSlurper
import io.schelm.artifact.ArtifactChecks
import io.schelm.runtime.ModelRenderFailure
import spock.lang.Issue
import spock.lang.Specification
import spock.lang.TempDir

import static io.schelm.distribution.PackageResolver.AdmissionAction.RESOLVE

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption

@Issue('https://github.com/schelm-io/schelm/issues/149')
class ReleaseRenderJourneySpec extends Specification {
    @TempDir Path checkout

    def 'Records API and Store produce one checked snapshot from their original, separately built Packages'() {
        given:
        copyRecords()
        Path api = checkout.resolve('workloads/api/deployment.yaml')
        Path store = checkout.resolve('workloads/store/deployment.yaml')
        Path preview = checkout.resolve('workloads/preview/deployment.yaml')
        [api, store, preview].each {
            Files.writeString(it, '\nrender: {defaultNamespace: records}\n', StandardOpenOption.APPEND)
        }
        String storeDescriptor = Files.readString(store)
        def release = select()
        release.admit(RESOLVE, null, null)
        def admitted = release.replay()
        def previewTarget = new GitOpsTarget(checkout, checkout.toString(), null, 'records-preview', null, null, 'test')
        GitOpsRenderer.resolve(previewTarget, null)
        def jars = admitted.members().values().collect { it.pair().application().product().role('applicationJar') }
        def parser = new YamlSlurper()

        when:
        def finished = GitOpsRenderer.renderRelease(release, admitted)
        def output = finished.snapshot().artifacts()
        def documents = output.collect { parser.parseText(it.content()) }
        def independent = GitOpsRenderer.render(previewTarget).artifacts().first()

        then:
        jars.toSet().size() == 2
        !Files.isSameFile(jars[0], jars[1])
        output*.path() == ['records-api/application.yaml', 'records-store/application.yaml']
        finished.sources()*.memberPath() == ['application.yaml', 'application.yaml']
        documents*.metadata*.name == ['records-api', 'records-store']
        documents*.data*.applicationVersion == [admitted.version(), admitted.version()]
        documents.every { !it.metadata.containsKey('namespace') }
        output.every { it.origins().first().source().relativePath() == 'records.render.groovy' }
        independent.path() == 'application.yaml'
        parser.parseText(independent.content()).metadata.name == 'records-preview'
        Files.notExists(checkout.resolve('published'))

        when: 'the Store member passes with a different default, but the complete group cannot share it'
        Files.writeString(store, storeDescriptor.replace('defaultNamespace: records', 'defaultNamespace: other'))
        renderRelease()

        then:
        def fallbackFailure = thrown(ArtifactChecks.CheckFailure)
        fallbackFailure.report().findings()*.code() == ['CONFLICTING_DEFAULT_NAMESPACE']
        fallbackFailure.report().findings().first().locations()*.path() == output*.path()

        when: 'the same identity is rendered by two individually valid original Scripts'
        Files.writeString(store, storeDescriptor)
        Files.writeString(checkout.resolve('workloads/store/application.yaml'),
                'serviceName: records-api\nconnector: {version: "3.2.0"}\n')
        renderRelease()

        then:
        def duplicate = thrown(ArtifactChecks.CheckFailure)
        duplicate.report().findings()*.code() == ['DUPLICATE_RESOURCE']
        duplicate.report().findings().first().locations()*.path() == output*.path()
        ExitClassification.classify(duplicate).status() == ExitStatus.CHECK

        when: 'a required check fails inside the Store member'
        Files.writeString(store, storeDescriptor.replace('defaultNamespace: records', 'defaultNamespace: ""'))
        renderRelease()

        then:
        def memberFailure = thrown(ModelRenderFailure)
        memberFailure.stage() == ModelRenderFailure.Stage.RENDERING
        memberFailure.cause.report().findings()*.code() == ['MISSING_NAMESPACE']
        memberFailure.cause.report().findings().first().locations()*.path() == ['application.yaml']
        ExitClassification.classify(memberFailure).status() == ExitStatus.CHECK
        Files.notExists(checkout.resolve('published'))
    }

    def 'a catalogued device name admits Packages but is invalid as a release output root'() {
        given:
        copyRecords()
        Path catalog = checkout.resolve('schelm-repo.yaml')
        Path selection = checkout.resolve('releases/records.yaml')
        Path descriptor = checkout.resolve('workloads/api/deployment.yaml')
        Files.writeString(catalog, Files.readString(catalog).replace('records-api', 'CON'))
        Files.writeString(selection, Files.readString(selection).replace('  records-api:', '  CON:'))
        Files.writeString(descriptor, Files.readString(descriptor).replace('deploymentId: records-api', 'deploymentId: CON'))
        def release = select()
        release.admit(RESOLVE, null, null)
        def admitted = release.replay()

        when:
        GitOpsRenderer.renderRelease(release, admitted)

        then:
        admitted.members().keySet().toList() == ['CON', 'records-store']
        def failure = thrown(OperationFailure)
        failure.stage() == OperationFailure.Stage.DESCRIPTOR
        failure.cause.message.contains('CON')
        ExitClassification.classify(failure).status() == ExitStatus.CONFIGURATION
    }

    private CheckoutRelease select() {
        def target = new GitOpsTarget(checkout, checkout.toString(), null, null, null, 'records', 'test')
        CheckoutRepository.select(target, CheckoutRepository.Command.RESOLVE).release()
    }

    private ReleaseArtifacts.Checked renderRelease() {
        def release = select()
        GitOpsRenderer.renderRelease(release, release.replay())
    }

    private void copyRecords() {
        Path fixture = Path.of(System.getProperty('schelm.cli.fixtures'), 'records')
        Files.walk(fixture).withCloseable { paths ->
            paths.forEach { source ->
                Path target = checkout.resolve(fixture.relativize(source))
                if (Files.isDirectory(source)) Files.createDirectories(target)
                else Files.copy(source, target)
            }
        }
    }
}
