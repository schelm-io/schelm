// SPDX-License-Identifier: Apache-2.0
package io.schelm.artifact

import spock.lang.Specification
import spock.lang.TempDir

import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.StandardCopyOption
import java.nio.file.Files
import java.nio.file.Path

class ArtifactPublisherSpec extends Specification {
    @TempDir Path temporary
    Path root
    Path staging
    Path backup

    def setup() {
        root = temporary.toRealPath().resolve('output')
        staging = root.resolveSibling('.output.schelm-staging')
        backup = root.resolveSibling('.output.schelm-backup')
    }

    def 'publication footprint planning is pure and does not require a parent or clear reserved state'() {
        given:
        def missing = temporary.resolve('missing/parent/rendered')
        Files.createDirectory(staging)
        Files.writeString(staging.resolve('retained.txt'), 'retained staging')
        Files.createDirectory(backup)
        Files.writeString(backup.resolve('retained.txt'), 'retained backup')

        when:
        def missingPlan = ArtifactPublisher.publicationPaths(missing)
        def existingPlan = ArtifactPublisher.publicationPaths(root.resolve('../output'))

        then:
        missingPlan.destination() == missing
        missingPlan.staging() == missing.resolveSibling('.rendered.schelm-staging')
        missingPlan.backup() == missing.resolveSibling('.rendered.schelm-backup')
        !Files.exists(missing.parent)
        existingPlan.destination() == root
        existingPlan.staging() == staging
        existingPlan.backup() == backup
        Files.readString(staging.resolve('retained.txt')) == 'retained staging'
        Files.readString(backup.resolve('retained.txt')) == 'retained backup'
    }

    def 'complete multi-media replacement preserves exact UTF-8 and removes all prior files and directories'() {
        given:
        def initial = snapshot('nested/a.txt': 'Grüße 🌍\r\n\n', 'data.json': '{ "a":1 }')
        new ArtifactPublisher(root).publish(initial, [])
        Files.writeString(root.resolve('nested/a.txt'), 'manually edited')
        Files.writeString(root.resolve('extra.txt'), 'extra')
        Files.createDirectory(root.resolve('extra-directory'))

        when:
        new ArtifactPublisher(root).publish(initial, [])

        then:
        state(root).keySet() == ['nested/a.txt', 'data.json'] as Set
        Files.readAllBytes(root.resolve('nested/a.txt')) == 'Grüße 🌍\r\n\n'.getBytes(StandardCharsets.UTF_8)
        Files.readString(root.resolve('data.json')) == '{ "a":1 }'
        !Files.exists(root.resolve('extra-directory'))
        noSiblings()

        when:
        new ArtifactPublisher(root).publish(snapshot('new.txt': 'new'), [])

        then:
        state(root).keySet() == ['new.txt'] as Set
        !Files.exists(root.resolve('nested'))
        noSiblings()
    }

    def 'empty snapshots produce an existing empty directory on first and repeated publication'() {
        when:
        new ArtifactPublisher(root).publish(snapshot(), [])

        then:
        emptyDirectory(root)
        noSiblings()

        when:
        new ArtifactPublisher(root).publish(snapshot('nested/a.txt': 'old'), [])
        new ArtifactPublisher(root).publish(snapshot(), [])

        then:
        emptyDirectory(root)
        noSiblings()
    }

    def 'explicit non Kubernetes checker blocks replacement for #status'() {
        given:
        oldOutput()
        def before = state(root)
        ArtifactChecks.Check<String> checker = { ArtifactSnapshot value, String expected ->
            assert value.artifacts()[0].content() == 'finished'
            assert expected == 'policy-input'
            [new ArtifactChecks.Finding(status, 'TEXT_POLICY', 'Required text policy failed', [], null)]
        }

        when:
        new ArtifactPublisher(root).publish(snapshot('new.txt': 'finished'), [new ArtifactChecks.Request(checker, 'policy-input')])

        then:
        def failure = thrown(ArtifactChecks.CheckFailure)
        failure.report().findings()[0].code() == 'TEXT_POLICY'
        state(root) == before
        noSiblings()

        where:
        status << ArtifactChecks.Status.values()
    }

    def 'checker exceptions and destination conflicts fail before staging and leave prior output unchanged'() {
        given:
        oldOutput()
        def before = state(root)

        when:
        new ArtifactPublisher(root).publish(value, checks)

        then:
        thrown(Exception)
        state(root) == before
        noSiblings()

        where:
        value                                                               | checks
        snapshot('a.txt': 'ok')                                              | [new ArtifactChecks.Request({ s, i -> throw new IllegalStateException('checker failed') } as ArtifactChecks.Check, null)]
        new ArtifactSnapshot([artifact('A.txt', 'a'), artifact('a.txt', 'b')], java.util.List.of()) | []
        snapshot('A/one.txt': 'one', 'a/two.txt': 'two')                        | []
    }

    def 'passing generic checker sees finished content before staging'() {
        given:
        def called = false
        ArtifactChecks.Check<String> checker = { value, expected ->
            assert value.artifacts()[0].content() == expected
            assert !Files.exists(staging)
            called = true
            []
        }

        when:
        new ArtifactPublisher(root).publish(snapshot('ok.txt': 'checked'), [new ArtifactChecks.Request(checker, 'checked')])

        then:
        called
        Files.readString(root.resolve('ok.txt')) == 'checked'
        noSiblings()
    }

    def 'later staging failure preserves old output and next command start removes partial staging'() {
        given:
        oldOutput()
        def before = state(root)

        when:
        new ArtifactPublisher(root).publish(snapshot('first.txt': 'staged', 'bad.txt': '\uD800'), [])

        then:
        def failure = thrown(IOException)
        !(failure instanceof ArtifactPublisher.FatalPublicationException)
        failure.message.contains('Cannot encode artifact as UTF-8: bad.txt')
        state(root) == before
        Files.readString(staging.resolve('first.txt')) == 'staged'
        !Files.exists(backup)

        when:
        new ArtifactPublisher(root)

        then:
        !Files.exists(staging)
        state(root) == before
    }

    def 'retained backup blocks a new command after clearing old staging without touching recovery data'() {
        given:
        oldOutput()
        Files.createDirectory(staging)
        Files.writeString(staging.resolve('stale.txt'), 'discard next time')
        Files.createDirectory(backup)
        Files.writeString(backup.resolve('recover.txt'), 'recover')
        def before = state(root)

        when:
        new ArtifactPublisher(root)

        then:
        def failure = thrown(IOException)
        !(failure instanceof ArtifactPublisher.FatalPublicationException)
        failure.message.contains('Retained backup blocks publication')
        failure.message.contains(backup.toString())
        !Files.exists(staging)
        Files.readString(backup.resolve('recover.txt')) == 'recover'
        state(root) == before
    }

    def 'publication area #which symlinks and files are rejected without following or deleting them'() {
        given:
        Path outside = Files.createDirectory(temporary.resolve('outside'))
        Files.writeString(outside.resolve('keep.txt'), 'outside')
        Path selected = [destination: root, staging: staging, backup: backup][which]
        if (link) Files.createSymbolicLink(selected, outside)
        else Files.writeString(selected, 'not a directory')

        when:
        new ArtifactPublisher(root)

        then:
        def failure = thrown(IOException)
        failure.message.contains('real directory')
        Files.readString(outside.resolve('keep.txt')) == 'outside'
        Files.exists(selected)

        where:
        which         | link
        'destination' | true
        'staging'     | true
        'backup'      | true
        'destination' | false
        'staging'     | false
        'backup'      | false
    }

    def 'cleanup removes descendant links rather than traversing outside the publication area'() {
        given:
        Path outside = Files.createDirectory(temporary.resolve('outside'))
        Files.writeString(outside.resolve('keep.txt'), 'outside')
        oldOutput()
        Files.createSymbolicLink(root.resolve('outside-link'), outside)
        Files.createDirectory(staging)
        Files.createSymbolicLink(staging.resolve('stale-link'), outside)

        when:
        new ArtifactPublisher(root).publish(snapshot('new/a.txt': 'new'), [])

        then:
        state(root).keySet() == ['new/a.txt'] as Set
        Files.readString(outside.resolve('keep.txt')) == 'outside'
        noSiblings()
    }

    def 'rename step #step failure afterMove #afterMove is fatal and retains the actual directory state'() {
        given:
        oldOutput()
        def moves = 0
        def publisher = new ArtifactPublisher(root, { Path source, Path target ->
            if (++moves == step) {
                if (afterMove) Files.move(source, target, StandardCopyOption.ATOMIC_MOVE)
                throw new IOException('injected directory rename failure')
            }
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE)
        } as ArtifactPublisher.Move)

        when:
        publisher.publish(snapshot('new.txt': 'new'), [])

        then:
        def failure = thrown(ArtifactPublisher.FatalPublicationException)
        failure.destination() == root
        failure.staging() == staging
        failure.backup() == backup
        [root, staging, backup].every { failure.message.contains(it.toString()) }
        failure.cause.message.contains('injected directory rename failure')
        !failure.message.contains('injected directory rename failure')
        if (step == 1 && !afterMove) {
            assert Files.readString(root.resolve('old.txt')) == 'old'
            assert Files.readString(staging.resolve('new.txt')) == 'new'
            assert !Files.exists(backup)
        } else {
            assert Files.readString(backup.resolve('old.txt')) == 'old'
            if (step == 2 && afterMove) {
                assert Files.readString(root.resolve('new.txt')) == 'new'
                assert !Files.exists(staging)
            } else {
                assert !Files.exists(root)
                assert Files.readString(staging.resolve('new.txt')) == 'new'
            }
        }

        where:
        step | afterMove
        1    | false
        1    | true
        2    | false
        2    | true
    }

    def 'unsupported atomic rename is fatal without retry or copy fallback'() {
        given:
        oldOutput()
        def attempts = 0
        def publisher = new ArtifactPublisher(root, { Path source, Path target ->
            attempts++
            throw new AtomicMoveNotSupportedException(source.toString(), target.toString(), 'unsupported filesystem')
        } as ArtifactPublisher.Move)

        when:
        publisher.publish(snapshot('new.txt': 'new'), [])

        then:
        def failure = thrown(ArtifactPublisher.FatalPublicationException)
        failure.cause instanceof AtomicMoveNotSupportedException
        attempts == 1
        Files.readString(root.resolve('old.txt')) == 'old'
        Files.readString(staging.resolve('new.txt')) == 'new'
        !Files.exists(backup)
    }

    def 'first publication promotion failure is fatal with staged output retained and no backup'() {
        given:
        def publisher = new ArtifactPublisher(root, { s, t -> throw new IOException('promotion failed') } as ArtifactPublisher.Move)

        when:
        publisher.publish(snapshot('new.txt': 'new'), [])

        then:
        thrown(ArtifactPublisher.FatalPublicationException)
        !Files.exists(root)
        !Files.exists(backup)
        Files.readString(staging.resolve('new.txt')) == 'new'
    }

    private void oldOutput() {
        Files.createDirectory(root)
        Files.writeString(root.resolve('old.txt'), 'old')
    }
    private static Artifact artifact(String path, String text) {
        new Artifact(path, path.endsWith('.json') ? 'application/json' : 'text/plain', text, [])
    }
    private static ArtifactSnapshot snapshot(Map<String, String> values = [:]) {
        new ArtifactSnapshot(values.collect { path, text -> artifact(path, text) }, java.util.List.of())
    }
    private static Map state(Path directory) {
        Files.walk(directory).withCloseable { paths ->
            paths.filter { Files.isRegularFile(it) }.toList().collectEntries { [(directory.relativize(it).toString()): Files.readAllBytes(it).toList()] }
        }
    }
    private static boolean emptyDirectory(Path directory) {
        Files.isDirectory(directory) && Files.list(directory).withCloseable { it.count() == 0 }
    }
    private boolean noSiblings() { !Files.exists(staging) && !Files.exists(backup) }
}
