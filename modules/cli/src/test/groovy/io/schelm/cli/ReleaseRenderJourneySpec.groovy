// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli

import groovy.yaml.YamlSlurper
import io.schelm.artifact.ArtifactPublisher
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

    def 'Records API and Store produce one checked snapshot from their original, separately built Packages'() {
        given:
        copyRecords()
        Path store = checkout.resolve('workloads/store/deployment.yaml')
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
        output*.path() == BUNDLES
        finished.sources()*.memberPath() == ['application.yaml', 'application.yaml']
        documents*.metadata*.name == ['records-api', 'records-store']
        documents*.data*.applicationVersion == [admitted.version(), admitted.version()]
        documents.every { !it.metadata.containsKey('namespace') }
        output.every { it.origins().first().source().relativePath() == 'records.render.groovy' }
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
        BUNDLES.every { result.err.contains(it) }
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
        def first = launch(['render', '--release', 'records', '-e', 'test'])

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
        def second = launch(['-q', 'render', '--release', 'records', '-e', 'test', '--output', DESTINATION])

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

    def 'a cold release attempts rendering before protecting and creating the parent in either output spelling'() {
        given:
        prepareRecords()
        Path store = checkout.resolve('workloads/store/application.yaml')
        String original = Files.readString(store)
        Path preview = checkout.resolve('workloads/preview/deployment.yaml')
        Files.writeString(preview, Files.readString(preview).replace('defaultNamespace: records-preview',
                'defaultNamespace: records-preview, output: published/releases/records'))
        Files.writeString(store, 'serviceName: [')
        Path destination = checkout.resolve(DESTINATION)

        when:
        def result = runRelease(override)

        then:
        result.code == 5
        result.err.contains("member='records-store'")
        Files.notExists(destination.parent)

        when:
        Files.writeString(store, original)
        def guarded = runRelease(override)

        then:
        guarded.code == 3
        guarded.err.contains('protected checkout path')
        Files.notExists(destination.parent)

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
        def result = launch(['-q', 'render', '--release', 'records', '-e', 'test'], step)

        then:
        result.code == code
        result.out.empty
        result.err.contains(phase)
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
        var result = launch(['render', '--release', 'records', '-e', 'test'], 0)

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
        int code = SchelmCli.run((['-q', 'render', '--checkout', checkout.toString(), '--release', 'records', '-e', 'test']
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
