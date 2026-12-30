// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import io.schelm.artifact.Artifact
import io.schelm.artifact.ArtifactSnapshot
import io.schelm.artifact.ArtifactPublisher
import io.schelm.artifact.FailingDirectoryPublisher
import org.slf4j.LoggerFactory
import spock.lang.Specification
import spock.lang.TempDir

import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions

class RenderOutputPolicySpec extends Specification {
    @TempDir File temporary

    def 'explicit dash writes exact YAML without constructing a publisher for #option'() {
        given:
        def output = new ByteArrayOutputStream()
        def errors = new ByteArrayOutputStream()
        int renders = 0

        when:
        def code = run((['render', temporary.path, '-e', 'test'] + option) as String[],
                new PrintStream(output), new PrintStream(errors), { a, b ->
                    renders++
                    new ArtifactSnapshot([new Artifact('application.yaml', 'application/yaml', '---\nvalue: 42\n', [])], [])
                }, { path -> throw new AssertionError('stdout must not construct a directory publisher') })

        then:
        code == 0
        renders == 1
        output.toString('UTF-8') == '---\nvalue: 42\n'
        errors.size() == 0

        where:
        option << [['-o', '-'], ['--output', '-'], ['--output=-']]
    }

    def 'explicit stdout rejects #mediaTypes with render exit 9 and no payload bytes'() {
        given:
        def output = new ByteArrayOutputStream()
        def errors = new ByteArrayOutputStream()
        def snapshot = new ArtifactSnapshot(mediaTypes.withIndex().collect { mediaType, index ->
            new Artifact("artifact-$index", mediaType, 'finished', [])
        }, [])

        when:
        def code = run(['-q', 'render', temporary.path, '-e', 'test', '--output=-'] as String[],
                new PrintStream(output), new PrintStream(errors), { a, b -> snapshot },
                { path -> throw new AssertionError('stdout must not construct a directory publisher') })

        then:
        code == 9
        output.size() == 0
        errors.toString('UTF-8').contains('[OUTPUT]')

        where:
        mediaTypes << [[], ['application/yaml', 'application/yaml'], ['text/plain']]
    }

    def 'directory command accepts generic multiple and empty finished artifacts in either option order'() {
        given:
        def directory = new File(temporary, 'output')
        Logger logger = LoggerFactory.getLogger(RenderOutputPolicy) as Logger
        Level previous = logger.level
        def events = new ListAppender<ILoggingEvent>()
        events.start()
        logger.addAppender(events)
        logger.level = Level.INFO
        def snapshot = new ArtifactSnapshot([
            new Artifact('nested/a.txt', 'text/plain', 'hello\r\n', []),
            new Artifact('values.json', 'application/json', '{"value":42}', [])], java.util.List.of())
        def output = new ByteArrayOutputStream()
        def errors = new ByteArrayOutputStream()

        when:
        def code = run(['render', '.', '--output', directory.path, '--environment', 'test'] as String[],
            new PrintStream(output), new PrintStream(errors), { checkout, environment ->
                assert environment == 'test'
                assert events.list.empty
                snapshot
            })

        then:
        code == 0
        output.size() == 0
        errors.size() == 0
        new File(directory, 'nested/a.txt').getText('UTF-8') == 'hello\r\n'
        new File(directory, 'values.json').getText('UTF-8') == '{"value":42}'
        events.list*.formattedMessage == ["Published 2 artifacts to ${directory.toPath().toRealPath()}".toString()]

        when:
        code = run(['render', '.', '--environment', 'test', '--output', directory.path] as String[],
            new PrintStream(output), new PrintStream(errors), { checkout, environment -> new ArtifactSnapshot([], java.util.List.of()) })

        then:
        code == 0
        output.size() == 0
        directory.isDirectory()
        directory.list().length == 0
        events.list.size() == 2
        events.list.last().formattedMessage == "Published 0 artifacts to ${directory.toPath().toRealPath()}"

        cleanup:
        logger.detachAppender(events)
        logger.level = previous
        events.stop()
    }

    def 'command start clears stale staging before rendering and ordinary render failure leaves old output unchanged'() {
        given:
        File root = new File(temporary, 'output')
        File staging = new File(temporary, '.output.schelm-staging')
        root.mkdir()
        new File(root, 'old.txt').text = 'old'
        staging.mkdir()
        new File(staging, 'stale.txt').text = 'stale'
        def output = new ByteArrayOutputStream()
        def errors = new ByteArrayOutputStream()

        when:
        def code = run(arguments(root), new PrintStream(output), new PrintStream(errors), { checkout, environment ->
            assert !staging.exists()
            throw new IllegalArgumentException('ordinary render failure')
        })

        then:
        code == 1
        output.size() == 0
        errors.toString('UTF-8').contains('Unexpected operation failure')
        new File(root, 'old.txt').text == 'old'
        !staging.exists()
    }

    def 'later staging error exits 11 with old output unchanged and partial staging retained'() {
        given:
        File root = new File(temporary, 'output')
        root.mkdir()
        new File(root, 'old.txt').text = 'old'
        def output = new ByteArrayOutputStream()
        def errors = new ByteArrayOutputStream()
        def snapshot = new ArtifactSnapshot([
            new Artifact('first.txt', 'text/plain', 'staged', []),
            new Artifact('bad.txt', 'text/plain', '\uD800', [])], java.util.List.of())

        when:
        def code = run(arguments(root), new PrintStream(output), new PrintStream(errors), { a, b -> snapshot })

        then:
        code == 11
        output.size() == 0
        errors.toString('UTF-8').contains('[OUTPUT]')
        new File(root, 'old.txt').text == 'old'
        new File(temporary, '.output.schelm-staging/first.txt').text == 'staged'
        !new File(temporary, '.output.schelm-backup').exists()
    }

    def 'actual directory rename failure at step #step exits 20 and reports retained paths'() {
        given:
        File root = new File(temporary, 'output')
        root.mkdir()
        new File(root, 'old.txt').text = 'old'
        def output = new ByteArrayOutputStream()
        def errors = new ByteArrayOutputStream()
        def snapshot = new ArtifactSnapshot([new Artifact('new.txt', 'text/plain', 'new', [])], java.util.List.of())

        when:
        def code = run(arguments(root), new PrintStream(output), new PrintStream(errors),
            { checkout, environment -> snapshot }, { path -> FailingDirectoryPublisher.open(path, step) })

        then:
        code == 20
        output.size() == 0
        def parent = temporary.toPath().toRealPath()
        def staging = parent.resolve('.output.schelm-staging')
        def backup = parent.resolve('.output.schelm-backup')
        errors.toString('UTF-8').contains('Fatal directory publication failure')
        errors.toString('UTF-8').contains('destination may be absent')
        [parent.resolve('output'), staging, backup].every { !errors.toString('UTF-8').contains(it.toString()) }
        Files.readString(staging.resolve('new.txt')) == 'new'
        if (step == 1) {
            assert new File(root, 'old.txt').text == 'old'
            assert !Files.exists(backup)
        } else {
            assert !root.exists()
            assert Files.readString(backup.resolve('old.txt')) == 'old'
        }

        where:
        step << [1, 2]
    }

    def 'unexpected backup is never adopted and blocks rendering with output exit 11'() {
        given:
        File root = new File(temporary, 'output')
        File staging = new File(temporary, '.output.schelm-staging')
        File backup = new File(temporary, '.output.schelm-backup')
        staging.mkdir()
        new File(staging, 'new.txt').text = 'discardable'
        backup.mkdir()
        new File(backup, 'old.txt').text = 'only complete old output'
        def output = new ByteArrayOutputStream()
        def errors = new ByteArrayOutputStream()

        when:
        def code = run(arguments(root), new PrintStream(output), new PrintStream(errors), { a, b ->
            throw new AssertionError('backup must block before rendering')
        })

        then:
        code == 11
        output.size() == 0
        !root.exists()
        !staging.exists()
        new File(backup, 'old.txt').text == 'only complete old output'
        errors.toString('UTF-8').contains('[OUTPUT_PREPARATION]')
        errors.toString('UTF-8').contains('check destination, staging and backup')
    }

    def 'post promotion backup deletion failure exits 21 explicitly preserving the complete new destination'() {
        given:
        def parent = temporary.toPath().toRealPath()
        File root = parent.resolve('output').toFile()
        def backup = parent.resolve('.output.schelm-backup')
        def staging = parent.resolve('.output.schelm-staging')
        root.mkdir()
        new File(root, 'old.txt').text = 'old'
        // Real filesystem fault: rename is permitted by the writable parent, but
        // deleting the old file from this read-only directory must fail.
        Files.setPosixFilePermissions(root.toPath(), PosixFilePermissions.fromString('r-x------'))
        def output = new ByteArrayOutputStream()
        def errors = new ByteArrayOutputStream()
        def snapshot = new ArtifactSnapshot([
            new Artifact('nested/new.txt', 'text/plain', 'new', []),
            new Artifact('values.json', 'application/json', '{"complete":true}', [])], java.util.List.of())

        when:
        def code = run(arguments(root), new PrintStream(output), new PrintStream(errors), { a, b -> snapshot })

        then:
        code == 21
        output.size() == 0
        new File(root, 'nested/new.txt').text == 'new'
        new File(root, 'values.json').text == '{"complete":true}'
        !new File(root, 'old.txt').exists()
        !Files.exists(staging)
        Files.readString(backup.resolve('old.txt')) == 'old'
        errors.toString('UTF-8').contains('new destination is complete; backup remains')
        [root.toPath(), staging, backup].every { !errors.toString('UTF-8').contains(it.toString()) }

        cleanup:
        if (Files.exists(backup)) Files.setPosixFilePermissions(backup, PosixFilePermissions.fromString('rwx------'))
        if (root.exists()) Files.setPosixFilePermissions(root.toPath(), PosixFilePermissions.fromString('rwx------'))
    }

    def 'protected #selection output is rejected before publisher or input evaluation without changing any checkout state'() {
        given:
        def area = temporary.toPath().resolve('area')
        def checkout = area.resolve('checkout')
        Files.createDirectories(checkout.resolve('.schelm/prepared/product/lib'))
        Files.createDirectories(checkout.resolve('rendered'))
        Files.writeString(checkout.resolve('schelm.yaml'), 'checkout descriptor')
        Files.createDirectories(checkout.resolve('locks/test/deployments'))
        Files.writeString(checkout.resolve('locks/test/deployments/orders.lock'), 'reviewed pins')
        Files.writeString(checkout.resolve('.schelm/prepared/product/lib/schema.jar'), 'verified product member')
        Files.writeString(checkout.resolve('rendered/application.yaml'), 'existing output')
        def checkoutAlias = temporary.toPath().resolve('checkout-alias')
        def cacheAlias = temporary.toPath().resolve('cache-alias')
        def areaAlias = temporary.toPath().resolve('area-alias')
        Files.createSymbolicLink(checkoutAlias, checkout)
        Files.createSymbolicLink(cacheAlias, checkout.resolve('.schelm'))
        Files.createSymbolicLink(areaAlias, area)
        def requested = [checkout: checkout, normalizedCheckout: checkout.resolve('missing/..'), ancestor: area,
            normalizedAncestor: checkout.resolve('..'), cache: checkout.resolve('.schelm'),
            existingPrepared: checkout.resolve('.schelm/prepared/product'), missingCacheOutput: checkout.resolve('.schelm/new-output'),
            normalizedCache: checkout.resolve('rendered/../.schelm/new-output'), aliasCheckout: checkoutAlias,
            aliasAncestor: areaAlias, aliasPrepared: cacheAlias.resolve('prepared/product'),
            aliasMissingCache: cacheAlias.resolve('new-output'), aliasCheckoutCache: checkoutAlias.resolve('.schelm/new-output')][selection]
        // Existing reserved paths must survive too: the publisher constructor normally clears staging.
        def normalized = requested.toAbsolutePath().normalize()
        def staging = normalized.parent.resolve('.' + normalized.fileName + '.schelm-staging')
        def backup = normalized.parent.resolve('.' + normalized.fileName + '.schelm-backup')
        Files.createDirectories(staging)
        Files.createDirectories(backup)
        Files.writeString(staging.resolve('retained.txt'), 'retained staging')
        Files.writeString(backup.resolve('retained.txt'), 'retained backup')
        def before = treeBytes(temporary.toPath())
        def output = new ByteArrayOutputStream()
        def errors = new ByteArrayOutputStream()

        when:
        def code = run(['render', (aliasedCheckout ? checkoutAlias : checkout).toString(), '--environment', 'test', '--output', requested.toString()] as String[],
            new PrintStream(output), new PrintStream(errors), { a, b -> throw new AssertionError('inputs must not be evaluated') },
            { path -> throw new AssertionError('publisher must not be constructed') })

        then:
        code == 3
        output.size() == 0
        errors.toString('UTF-8').contains('Output directory must not replace')
        treeBytes(temporary.toPath()) == before

        where:
        selection             | aliasedCheckout
        'checkout'            | false
        'normalizedCheckout'  | false
        'ancestor'            | false
        'normalizedAncestor'  | false
        'cache'               | false
        'existingPrepared'    | false
        'missingCacheOutput'  | false
        'normalizedCache'     | false
        'aliasCheckout'       | false
        'aliasAncestor'       | false
        'aliasPrepared'       | false
        'aliasMissingCache'   | false
        'aliasCheckoutCache'  | false
        'checkout'            | true
    }

    def 'publisher #role #placement collision is rejected before publisher construction or input evaluation'() {
        given:
        def area = Files.createDirectory(temporary.toPath().resolve('area'))
        def outputPath = area.resolve('rendered')
        def planned = ArtifactPublisher.publicationPaths(outputPath)
        def sibling = role == 'staging' ? planned.staging() : planned.backup()
        def other = role == 'staging' ? planned.backup() : planned.staging()
        def checkout = placement in ['pathAlias', 'cacheAlias'] ? temporary.toPath().resolve('checkout')
            : placement == 'ancestorAlias' ? temporary.toPath().resolve('owner/nested/checkout')
            : placement == 'ancestor' ? sibling.resolve('nested/checkout') : sibling
        Files.createDirectories(checkout.resolve('.schelm/prepared/product/lib'))
        Files.writeString(checkout.resolve('schelm.yaml'), 'descriptor')
        Files.createDirectories(checkout.resolve('locks/test/deployments'))
        Files.writeString(checkout.resolve('locks/test/deployments/orders.lock'), 'pins')
        Files.writeString(checkout.resolve('.schelm/prepared/product/lib/schema.jar'), 'verified member')
        Files.createDirectories(outputPath)
        Files.writeString(outputPath.resolve('application.yaml'), 'previous complete output')
        Files.createDirectories(other)
        Files.writeString(other.resolve('retained.txt'), 'retained publication sibling')
        if (placement == 'pathAlias') Files.createSymbolicLink(sibling, checkout)
        if (placement == 'cacheAlias') Files.createSymbolicLink(sibling, checkout.resolve('.schelm'))
        if (placement == 'ancestorAlias') Files.createSymbolicLink(sibling, temporary.toPath().resolve('owner'))
        if (placement == 'normalized') outputPath = area.resolve('missing/../rendered')
        if (placement == 'parentAlias') {
            def alias = Files.createSymbolicLink(temporary.toPath().resolve('area-alias'), area)
            outputPath = alias.resolve('rendered')
        }
        def before = treeBytes(temporary.toPath())
        def output = new ByteArrayOutputStream()
        def errors = new ByteArrayOutputStream()

        when:
        def code = run(['render', checkout.toString(), '--environment', 'test', '--output', outputPath.toString()] as String[],
            new PrintStream(output), new PrintStream(errors), { a, b -> throw new AssertionError('inputs must not be evaluated') },
            { path -> throw new AssertionError('publisher must not be constructed') })

        then:
        code == 3
        output.size() == 0
        errors.toString('UTF-8').contains('Output directory must not replace')
        !errors.toString('UTF-8').contains('Retained backup blocks publication')
        treeBytes(temporary.toPath()) == before

        where:
        role      | placement
        'staging' | 'equal'
        'backup'  | 'equal'
        'staging' | 'ancestor'
        'backup'  | 'ancestor'
        'staging' | 'normalized'
        'backup'  | 'normalized'
        'staging' | 'parentAlias'
        'backup'  | 'parentAlias'
        'staging' | 'pathAlias'
        'backup'  | 'pathAlias'
        'staging' | 'ancestorAlias'
        'backup'  | 'ancestorAlias'
        'staging' | 'cacheAlias'
        'backup'  | 'cacheAlias'
    }

    def 'ordinary checkout rendered output remains allowed and preserves its inputs'() {
        given:
        def checkout = temporary.toPath().resolve('checkout')
        Files.createDirectories(checkout.resolve('.schelm/prepared/product'))
        Files.writeString(checkout.resolve('schelm.yaml'), 'descriptor')
        Files.createDirectories(checkout.resolve('locks/test/deployments'))
        Files.writeString(checkout.resolve('locks/test/deployments/orders.lock'), 'pins')
        Files.writeString(checkout.resolve('.schelm/prepared/product/member.jar'), 'verified member')
        def output = new ByteArrayOutputStream()
        def errors = new ByteArrayOutputStream()

        when:
        def code = run(['render', checkout.toString(), '--environment', 'test', '--output', checkout.resolve('rendered').toString()] as String[],
            new PrintStream(output), new PrintStream(errors), { a, b ->
                new ArtifactSnapshot([new Artifact('application.yaml', 'application/yaml', 'completed', [])], java.util.List.of())
            })

        then:
        code == 0
        output.size() == 0
        errors.size() == 0
        Files.readString(checkout.resolve('rendered/application.yaml')) == 'completed'
        Files.readString(checkout.resolve('schelm.yaml')) == 'descriptor'
        Files.readString(checkout.resolve('locks/test/deployments/orders.lock')) == 'pins'
        Files.readString(checkout.resolve('.schelm/prepared/product/member.jar')) == 'verified member'
    }

    private static Map treeBytes(java.nio.file.Path root) {
        Files.walk(root).withCloseable { paths ->
            paths.toList().collectEntries { path ->
                [(root.relativize(path).toString()): Files.isSymbolicLink(path) ? 'link:' + Files.readSymbolicLink(path)
                    : Files.isDirectory(path) ? 'directory' : Files.readAllBytes(path).encodeHex().toString()]
            }
        }
    }

    def 'interrupted callable output policy never opens publisher or renderer and retains interruption'() {
        given:
        def staging = new File(temporary, '.output.schelm-staging')
        staging.mkdir()
        new File(staging, 'retained.txt').text = 'retained staging'
        def policy = new RenderOutputPolicy({ path -> throw new AssertionError('must not open publisher') })

        when:
        Thread.currentThread().interrupt()
        policy.execute(temporary, 'test', new File(temporary, 'output').path, new PrintWriter(new StringWriter()),
                { a, b -> throw new AssertionError('must not render') })

        then:
        thrown(java.util.concurrent.CancellationException)
        Thread.currentThread().isInterrupted()
        new File(staging, 'retained.txt').text == 'retained staging'

        cleanup:
        Thread.interrupted()
    }

    def 'interruption reported by rendering prevents any new publication with old output intact'() {
        given:
        File output = new File(temporary, 'output')
        output.mkdir()
        new File(output, 'old.txt').text = 'complete previous output'
        def policy = new RenderOutputPolicy()

        when:
        policy.execute(temporary, 'test', output.path, new PrintWriter(new StringWriter()), { a, b ->
            Thread.currentThread().interrupt()
            new ArtifactSnapshot([new Artifact('new.yaml', 'application/yaml', 'new', [])], java.util.List.of())
        })

        then:
        thrown(java.util.concurrent.CancellationException)
        Thread.currentThread().isInterrupted()
        output.list().toList() == ['old.txt']
        new File(output, 'old.txt').text == 'complete previous output'
        !new File(temporary, '.output.schelm-backup').exists()

        cleanup:
        Thread.interrupted()
    }

    private static int run(String[] args, PrintStream out, PrintStream err,
                           java.util.function.BiFunction renderer,
                           RenderOutputPolicy.PublisherFactory publishers = io.schelm.artifact.ArtifactPublisher::new) {
        SchelmCli.run(args, out, err, [:], { selected ->
            new io.schelm.cli.invocation.RenderHandler(selected, { target, destination, writer, policy ->
                policy.execute(target.cwd().resolve(target.target()).toFile(), target.stage(), destination, writer, renderer)
            }, new RenderOutputPolicy(publishers))
        })
    }

    private static String[] arguments(File root) {
        ['render', '.', '--environment', 'test', '--output', root.path] as String[]
    }
}
