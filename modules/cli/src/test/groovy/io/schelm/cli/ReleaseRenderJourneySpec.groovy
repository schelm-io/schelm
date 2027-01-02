// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli

import groovy.yaml.YamlSlurper
import io.schelm.artifact.ArtifactPublisher
import io.schelm.artifact.ArtifactSnapshot
import io.schelm.artifact.FailingDirectoryPublisher
import spock.lang.Issue
import spock.lang.See
import spock.lang.Specification
import spock.lang.Tag
import spock.lang.TempDir

import static io.schelm.distribution.PackageResolver.AdmissionAction.RESOLVE

import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.TimeUnit

@Issue('https://github.com/schelm-io/schelm/issues/149')
class ReleaseRenderJourneySpec extends Specification {
    @TempDir Path checkout
    @TempDir Path streams

    static final String DESTINATION = 'published/releases/records/test'
    static final List<String> BUNDLES = ['records-api/application.yaml', 'records-store/application.yaml']

    @Tag('documentary')
    @See('https://github.com/schelm-io/schelm/blob/main/modules/cli/README.md#render-a-checked-snapshot-from-java')
    def 'Records API and Store produce one checked snapshot from their original, separately built Packages'() {
        given:
        copyRecords()
        Path store = checkout.resolve('workloads/store/deployment.yaml')
        String storeDescriptor = Files.readString(store)
        def release = select()
        release.admit(RESOLVE, null, null)
        def proof = release.replayForRender()
        def admitted = proof.proofFor(release)
        def releaseTarget = new GitOpsTarget(checkout, checkout.toString(), null, null, null, 'records', 'test')
        def previewTarget = new GitOpsTarget(checkout, checkout.toString(), null, 'records-preview', null, null, 'test')
        GitOpsRenderer.resolve(previewTarget, null)
        def jars = admitted.members().values().collect { it.pair().application().product().role('applicationJar') }
        def parser = new YamlSlurper()

        when:
        def finished = GitOpsRenderer.renderRelease(release, proof)
        def output = finished.snapshot().artifacts()
        def documents = output.collect { parser.parseText(it.content()) }
        ArtifactSnapshot snapshot = GitOpsRenderer.render(releaseTarget)
        def independent = GitOpsRenderer.render(previewTarget).artifacts().first()

        then:
        jars.toSet().size() == 2
        !Files.isSameFile(jars[0], jars[1])
        output*.path() == BUNDLES
        finished.sources()*.memberPath() == ['application.yaml', 'application.yaml']
        documents*.metadata*.name == ['records-api', 'records-store']
        documents*.data*.applicationVersion == [admitted.version(), admitted.version()]
        documents.every { !it.metadata.containsKey('namespace') }
        output.every { it.origins().first().source().relativePath() == 'records.render.groovy' }
        snapshot.artifacts()*.path() == BUNDLES
        snapshot.artifacts()*.content() == output*.content()
        independent.path() == 'application.yaml'
        parser.parseText(independent.content()).metadata.name == 'records-preview'
        Files.notExists(checkout.resolve('published'))

        when:
        def result = runRelease()
        def destination = checkout.resolve(DESTINATION)
        def previous = publishedFiles(destination)

        then:
        result.code == 0
        result.out.empty
        previous == output.collect { [it.path(), it.content().getBytes('UTF-8')] }

        when: 'the Store member passes with a different default, but the complete group cannot share it'
        Files.writeString(store, storeDescriptor.replace('defaultNamespace: records', 'defaultNamespace: other'))
        result = runRelease()

        then:
        result.code == 10
        result.out.empty
        result.err.contains('CONFLICTING_DEFAULT_NAMESPACE')
        result.err.contains('Align member namespace defaults')
        result.err.readLines().any { it.contains("artifact='records-api/application.yaml'") &&
                it.contains("document=1; fallback namespace='records'") }
        result.err.readLines().any { it.contains("artifact='records-store/application.yaml'") &&
                it.contains("document=1; fallback namespace='other'") }
        publishedFiles(destination) == previous

        when: 'the same identity is rendered by two individually valid original Scripts'
        Files.writeString(store, storeDescriptor)
        Files.writeString(checkout.resolve('workloads/store/application.yaml'),
                'serviceName: records-api\nconnector: {version: "3.2.0"}\n')
        result = runRelease()

        then:
        result.code == 10
        result.out.empty
        result.err.contains('DUPLICATE_RESOURCE')
        result.err.contains("group=''; kind='ConfigMap'; effective namespace='records'; name='records-api'")
        BUNDLES.each { path ->
            assert result.err.readLines().any { it.contains("artifact='$path'") && it.contains("member path='application.yaml'")
                    && it.contains('document=1') && it.contains('records.render.groovy') }
        }
        publishedFiles(destination) == previous

        when: 'a required check fails inside the Store member'
        Files.writeString(store, storeDescriptor.replace('defaultNamespace: records', 'defaultNamespace: ""'))
        result = runRelease()

        then:
        result.code == 10
        result.err.contains('RENDERING')
        result.err.contains('MISSING_NAMESPACE')
        result.err.contains("member='records-store'")
        result.err.contains("artifact='records-store/application.yaml'")
        publishedFiles(destination) == previous

        when: 'a separately admitted fault copy fails in the Store Script'
        Files.writeString(store, storeDescriptor)
        useFailingStoreScript()
        resolveRecords()
        result = runRelease()

        then:
        result.code == 9
        result.err.contains('RENDERING')
        result.err.contains("member='records-store'")
        !result.err.contains('SECRET_RELEASE_BODY')
        !result.err.contains('.schelm/')
        result.out.empty
        publishedFiles(destination) == previous
    }

    @Tag('documentary')
    @See('https://github.com/schelm-io/schelm/blob/main/modules/cli/README.md#publish-a-release')
    def 'publish both Records bundles to the fixed directory with empty stdout'() {
        given:
        prepareRecords()
        Path destination = checkout.resolve(DESTINATION)

        when:
        def first = launch(['render', '--release', 'records', '-s', 'test'])

        then:
        first.code == 0
        first.out.empty
        first.err.contains("Rendering release 'records', stage 'test'")
        first.err.contains("Published 2 artifacts for release 'records', stage 'test' to")
        first.err.contains(DESTINATION)
        bundles(destination) == BUNDLES

        when:
        def previous = BUNDLES.collect { Files.readAllBytes(destination.resolve(it)) }
        destination.toFile().deleteDir()
        Files.delete(destination.parent)
        def second = launch(['-q', 'render', '--release', 'records', '-s', 'test', '--output', DESTINATION])

        then:
        second.code == 0
        second.out.empty
        second.err.empty
        bundles(destination) == BUNDLES
        BUNDLES.collect { Files.readAllBytes(destination.resolve(it)) } == previous

        when: 'the callable host sends the quiet result to its own streams'
        def callable = runRelease(['-o', DESTINATION])

        then:
        callable == [code: 0, out: '', err: '']
        BUNDLES.collect { Files.readAllBytes(destination.resolve(it)) } == previous
    }

    def 'release output protection runs before authored Models for either spelling with warm parent #warm'() {
        given:
        prepareRecords()
        Path preview = checkout.resolve('workloads/preview/deployment.yaml')
        String independent = Files.readString(preview)
        Files.writeString(preview, independent.replace('defaultNamespace: records-preview',
                'defaultNamespace: records-preview, output: published/releases/records'))
        Path project = checkout.resolve('ops/project.yaml')
        Files.writeString(project, Files.readString(project).replace('ops/test.yaml', 'ops/test.groovy'))
        Path callback = checkout.resolve('authored-model-ran')
        Files.writeString(checkout.resolve('ops/test.groovy'), """
            new File(new URI('${callback.toUri().toASCIIString()}')).text = 'evaluated'
            platform { zone 'records-test' }
        """.stripIndent())
        Path destination = checkout.resolve(DESTINATION)
        if (warm) Files.createDirectories(destination.parent)

        when:
        def result = runRelease(override)

        then:
        result.code == 3
        result.err.contains('protected checkout path')
        result.out.empty
        Files.notExists(callback)
        Files.notExists(destination)
        Files.exists(destination.parent) == warm

        when:
        Files.writeString(preview, independent)
        def accepted = runRelease(override)

        then:
        accepted.code == 0
        Files.readString(callback) == 'evaluated'

        where:
        [warm, override] << [[false, true], [[], ['-o', DESTINATION]]].combinations()
    }

    def 'a cold valid release destination stays absent after a Model failure'() {
        given:
        prepareRecords()
        Files.writeString(checkout.resolve('workloads/store/application.yaml'), 'serviceName: [')

        when:
        def result = runRelease(override)

        then:
        result.code == 5
        result.err.contains("member='records-store'")
        result.out.empty
        Files.notExists(checkout.resolve(DESTINATION).parent)

        where:
        override << [[], ['-o', DESTINATION]]
    }

    def 'proof failure leaves startup state untouched and a retained backup blocks a warm render'() {
        given:
        prepareRecords()
        var paths = ArtifactPublisher.publicationPaths(checkout.resolve(DESTINATION))
        [paths.destination(), paths.staging(), paths.backup()].each {
            Files.createDirectories(it)
            Files.writeString(it.resolve('sentinel'), it.fileName.toString())
        }
        Path selection = checkout.resolve('releases/records.yaml')
        String original = Files.readString(selection)

        when:
        Files.writeString(selection, original.replace('records-store-package-', 'missing-store-package-'))
        def rejected = runRelease()

        then:
        rejected.code == 6
        Files.readString(paths.staging().resolve('sentinel')) == paths.staging().fileName.toString()

        when:
        Files.writeString(selection, original)
        Files.writeString(checkout.resolve('workloads/store/application.yaml'), 'serviceName: [')
        def blocked = runRelease()

        then:
        blocked.code == 11
        blocked.err.contains('OUTPUT_PREPARATION')
        Files.notExists(paths.staging())
        Files.readString(paths.destination().resolve('sentinel')) == 'test'
        Files.readString(paths.backup().resolve('sentinel')) == paths.backup().fileName.toString()
    }

    def 'release publisher failure at #phase retains the real replacement state'() {
        given:
        prepareRecords()
        var paths = ArtifactPublisher.publicationPaths(checkout.resolve(DESTINATION))
        assert runRelease() == [code: 0, out: '', err: '']
        def old = publishedFiles(paths.destination())
        Path storeModel = checkout.resolve('workloads/store/application.yaml')
        Files.writeString(storeModel, Files.readString(storeModel).replace('3.2.0', '3.2.1'))
        if (phase == 'CLEANUP_BACKUP')
            Files.setPosixFilePermissions(paths.destination().resolve('records-api'),
                    PosixFilePermissions.fromString('r-x------'))

        when:
        def result = launch(['-q', 'render', '--release', 'records', '-s', 'test'], step)

        then:
        result.code == code
        result.out.empty
        result.err.contains(phase)
        result.err.contains("release='records'; stage='test'")
        !result.err.contains('Published ')
        !result.err.contains('SECRET_PUBLICATION_SENTINEL')
        def replacement = code == 20 ? paths.staging() : paths.destination()
        bundles(replacement) == BUNDLES
        BUNDLES.eachWithIndex { path, index ->
            def doc = new YamlSlurper().parse(replacement.resolve(path).toFile())
            assert doc.metadata.name == path.split('/')[0]
            assert doc.data == [applicationVersion: '0.1.0-SNAPSHOT', connectorVersion: index == 0 ? '3.2.0' : '3.2.1',
                                zone: 'records-test']
        }
        if (code == 20) {
            assert Files.exists(paths.destination()) == (step == 1)
            assert Files.exists(paths.backup()) == (step == 2)
            assert publishedFiles(step == 1 ? paths.destination() : paths.backup()) == old
        } else {
            assert Files.notExists(paths.staging())
            assert result.err.contains('new destination is complete; backup remains')
            assert Files.isDirectory(paths.backup())
            assert Files.readAllBytes(paths.backup().resolve('records-api/application.yaml')) == old[0][1]
        }

        cleanup:
        for (Path directory : [paths.destination(), paths.backup()].collect { it.resolve('records-api') })
            if (Files.isDirectory(directory))
                Files.setPosixFilePermissions(directory, PosixFilePermissions.fromString('rwx------'))

        where:
        phase                 | code | step
        'RETIRE_DESTINATION'  | 20   | 1
        'PROMOTE_STAGING'     | 20   | 2
        'CLEANUP_BACKUP'      | 21   | null
    }

    def 'cooperative cancellation after warm startup leaves the previous release directory intact'() {
        given:
        prepareRecords()
        var paths = ArtifactPublisher.publicationPaths(checkout.resolve(DESTINATION))
        assert runRelease() == [code: 0, out: '', err: '']
        def old = publishedFiles(paths.destination())
        Files.createDirectories(paths.staging())

        when:
        var result = launch(['render', '--release', 'records', '-s', 'test'], 0)

        then:
        result.code == 12
        result.out.empty
        !result.err.contains('Published ')
        publishedFiles(paths.destination()) == old
        Files.notExists(paths.staging())
        Files.notExists(paths.backup())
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
        def proof = release.replayForRender()

        when:
        GitOpsRenderer.renderRelease(release, proof)

        then:
        proof.proofFor(release).members().keySet().toList() == ['CON', 'records-store']
        def failure = thrown(OperationFailure)
        failure.stage() == OperationFailure.Stage.DESCRIPTOR
        failure.cause.message.contains('CON')
        ExitClassification.classify(failure).status() == ExitStatus.CONFIGURATION
    }

    def 'admission for a same-labelled release with different Package choices cannot render this selection'() {
        given:
        prepareRecords()
        def original = select()
        def originalProof = original.replayForRender()
        Path input = checkout.resolve('releases/records.yaml')
        Files.writeString(input, Files.readString(input)
                .replace('id: records-store, location: packages/records-store-', 'id: records-api, location: packages/records-api-'))
        def changed = select()
        changed.admit(RESOLVE, null, null)
        def changedProof = changed.replayForRender()
        def first = originalProof.proofFor(original)
        def second = changedProof.proofFor(changed)

        expect:
        [first.release(), first.stage(), first.version(), first.members().keySet()] ==
                [second.release(), second.stage(), second.version(), second.members().keySet()]
        first.members()['records-store'].pair().application().product().metadata().id == 'records-store'
        second.members()['records-store'].pair().application().product().metadata().id == 'records-api'

        when:
        GitOpsRenderer.renderRelease(changed, originalProof)

        then:
        def rejected = thrown(OperationFailure)
        rejected.stage() == OperationFailure.Stage.DESCRIPTOR
        rejected.cause.message.contains('exact checkout selection')

        when:
        def artifacts = GitOpsRenderer.renderRelease(changed, changedProof).snapshot().artifacts()

        then:
        artifacts*.path() == BUNDLES
        artifacts.each { artifact ->
            String deployment = artifact.path().split('/')[0]
            def doc = new YamlSlurper().parseText(artifact.content())
            Map expected = ['schelm.io/deployment-id': deployment, 'schelm.io/managed-by': 'schelm',
                            'schelm.io/package': 'records-api', 'schelm.io/package-version': '0.1.0-SNAPSHOT',
                            'schelm.io/environment': 'test']
            assert doc.metadata.annotations.subMap(expected.keySet()) == expected
        }
    }

    def 'callable release publication retains the typed fatal outcome and its paths'() {
        given:
        prepareRecords()
        assert runRelease() == [code: 0, out: '', err: '']
        def paths = ArtifactPublisher.publicationPaths(checkout.resolve(DESTINATION))
        def request = new GitOpsTarget(checkout, checkout.toString(), null, null, null, 'records', 'test')
        def publisher = new RenderOutputPolicy({ path -> FailingDirectoryPublisher.open(path, 2) })
        def out = new StringWriter()

        when:
        GitOpsRenderer.renderTo(request, null, new PrintWriter(out), publisher)

        then:
        def failure = thrown(ReleaseRenderFailure)
        failure.release == 'records'
        failure.stage == 'test'
        def fatal = failure.cause as ArtifactPublisher.FatalPublicationException
        fatal.phase() == ArtifactPublisher.PublicationPhase.PROMOTE_STAGING
        [fatal.destination(), fatal.staging(), fatal.backup()] == [paths.destination(), paths.staging(), paths.backup()]
        def classification = ExitClassification.classify(failure)
        classification.status() == ExitStatus.PUBLICATION
        classification.diagnostic().is(fatal)
        out.toString().empty
    }

    @Issue('https://github.com/schelm-io/schelm/issues/191')
    def 'publication rejects a change to the effective selection after replay'() {
        given:
        prepareRecords()
        assert runRelease() == [code: 0, out: '', err: '']
        Path destination = checkout.resolve(DESTINATION)
        def previous = publishedFiles(destination)
        Path catalog = checkout.resolve('schelm-repo.yaml')
        def request = new GitOpsTarget(checkout, checkout.toString(), null, null, null, 'records', 'test')
        def publisher = new RenderOutputPolicy({ path ->
            assert path == destination
            Files.writeString(catalog, Files.readString(catalog).replace('scope: store-inputs}', 'scope: store-inputs, eligibleStages: [prod]}'))
            new ArtifactPublisher(path)
        })

        when:
        GitOpsRenderer.renderTo(request, null, new PrintWriter(new StringWriter()), publisher)

        then:
        def failure = thrown(ReleaseRenderFailure)
        failure.cause.stage() == OperationFailure.Stage.OUTPUT_PROTECTION
        failure.cause.cause.message.contains('Release selection documents changed before publication')
        publishedFiles(destination) == previous
    }

    private CheckoutRelease select() {
        def target = new GitOpsTarget(checkout, checkout.toString(), null, null, null, 'records', 'test')
        CheckoutRepository.select(target, CheckoutRepository.Command.RESOLVE).release()
    }

    private void prepareRecords() {
        copyRecords()
        resolveRecords()
    }

    private void copyRecords() {
        checkout = checkout.toRealPath()
        ResolvedFixture.copyTree(Path.of(System.getProperty('schelm.cli.fixtures'), 'records'), checkout)
    }

    private void resolveRecords() {
        select().admit(RESOLVE, null, null)
    }

    private void useFailingStoreScript() {
        Path selection = checkout.resolve('releases/records.yaml')
        Path variant = checkout.resolve('packages/store-render-failure.zip')
        Files.copy(checkout.resolve('packages/records-store-package-0.1.0-SNAPSHOT.zip'), variant)
        FileSystems.newFileSystem(variant).withCloseable { zip ->
            Files.writeString(zip.getPath('/render/records.render.groovy'), 'throw new IllegalStateException("SECRET_RELEASE_BODY")')
        }
        Files.writeString(selection, Files.readString(selection).replace('records-store-package-0.1.0-SNAPSHOT.zip', variant.fileName.toString()))
    }

    private static List<String> bundles(Path destination) {
        Files.walk(destination).withCloseable { paths ->
            paths.filter { Files.isRegularFile(it) }.map { destination.relativize(it).toString() }.sorted().toList()
        }
    }

    private static List<List> publishedFiles(Path destination) {
        bundles(destination).collect { [it, Files.readAllBytes(destination.resolve(it))] }
    }

    private Map runRelease(List<String> override = []) {
        var output = new ByteArrayOutputStream()
        var errors = new ByteArrayOutputStream()
        int code = SchelmCli.run((['-q', 'render', '--checkout', checkout.toString(), '--release', 'records', '-s', 'test']
                + override.collect { it == DESTINATION ? checkout.resolve(it).toString() : it }) as String[],
                new PrintStream(output), new PrintStream(errors), [:])
        [code: code, out: output.toString('UTF-8'), err: errors.toString('UTF-8')]
    }

    private Map launch(List<String> args, Integer step = null) {
        Path out = Files.createTempFile(streams, 'stdout-', '.txt')
        Path err = Files.createTempFile(streams, 'stderr-', '.txt')
        String jar = System.getProperty('schelm.cli.jar')
        List<String> entry = ['-jar', jar]
        if (step != null) {
            String classpath = [jar, PublicationFailureLauncher, io.schelm.artifact.FailingDirectoryPublisher].collect {
                it instanceof Class ? it.protectionDomain.codeSource.location.toURI().getPath() : it
            }.join(File.pathSeparator)
            entry = ['-cp', classpath, PublicationFailureLauncher.name, step.toString()]
        }
        def builder = new ProcessBuilder(JourneyJava.command() + entry + args).directory(checkout.toFile())
                .redirectOutput(out.toFile()).redirectError(err.toFile())
        builder.environment().keySet().removeIf { it.startsWith('SCHELM_') }
        def process = builder.start()
        process.outputStream.close()
        try {
            assert process.waitFor(35, TimeUnit.SECONDS): 'packaged CLI exceeded deadline'
            [code: process.exitValue(), out: Files.readString(out), err: Files.readString(err)]
        } finally {
            if (process.alive) process.destroyForcibly()
        }
    }
}
