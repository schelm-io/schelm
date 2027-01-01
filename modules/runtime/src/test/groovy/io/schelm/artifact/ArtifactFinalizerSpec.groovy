// SPDX-License-Identifier: Apache-2.0
package io.schelm.artifact

import io.schelm.renderexec.ContributionContent
import io.schelm.renderexec.ContributionLedger
import io.schelm.renderplan.SourceIdentity
import io.schelm.renderplan.InputRoot
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.Unroll

import static io.schelm.artifact.ArtifactFinalizer.Assignment.*

class ArtifactFinalizerSpec extends Specification {
    static ContributionLedger ledger(int count) {
        new ContributionLedger((0..<count).collect { int i ->
            new ContributionLedger.Contribution(new ContributionContent("text-$i", 'text/plain'),
                new ContributionLedger.Origin(new SourceIdentity(new InputRoot('root', Path.of('/tmp')),  "entry-${i}.render.groovy", URI.create("file:/entry-$i")),
                    'test', i, 0, 'Literal', 0))
        }, java.util.List.of())
    }

    def 'explicit addressing snapshots content and preserves ledger and declared order'() {
        given:
        def input = ledger(2)
        def before = ledger(2)
        def assignments = [single(1, 'nested/../b.txt'), single(0, 'a.txt')]

        when:
        def result = new ArtifactFinalizer().finish(input, assignments)
        assignments.clear()

        then:
        result.artifacts()*.path() == ['b.txt', 'a.txt']
        result.artifacts()*.content() == ['text-1', 'text-0']
        result.artifacts()*.origins() == [[input.contributions()[1].origin()], [input.contributions()[0].origin()]]
        input == before
        result == new ArtifactFinalizer().finish(input, [single(1, 'b.txt'), single(0, 'a.txt')])
        ArtifactChecks.check(result, []).passed()

        when:
        result.artifacts().clear()
        then:
        thrown(UnsupportedOperationException)
        when:
        result.artifacts()[0].origins().clear()
        then:
        thrown(UnsupportedOperationException)
    }

    def 'empty is a valid complete artifact snapshot'() {
        expect:
        new ArtifactFinalizer().finish(ledger(0), []) == new ArtifactSnapshot([], java.util.List.of())
        ArtifactChecks.check(new ArtifactSnapshot([], java.util.List.of()), []).passed()
    }

    @Unroll
    def 'rejects #label assignment without releasing a snapshot'() {
        given:
        def input = ledger(2)
        def result = null
        when:
        result = new ArtifactFinalizer().finish(input, assignments)
        then:
        def failure = thrown(ArtifactFinalizer.FinalizationFailure)
        result == null
        failure.message.contains(message)
        failure.origins() == originIndexes.collect { input.contributions()[it].origin() }
        where:
        label       | assignments                                               | message    | originIndexes
        'missing'   | [single(0, 'a')]                                         | 'Missing'  | [1]
        'repeated'  | [single(0, 'a'), single(0, 'b'), single(1, 'c')]            | 'Repeated' | [0]
        'unknown'   | [single(0, 'a'), single(2, 'c')]                            | 'Unknown'  | []
        'negative'  | [single(-1, 'a')]                                         | 'Unknown'  | []
    }

    @Unroll
    def 'portable path #path normalizes to #normalized'() {
        expect:
        ArtifactPath.normalize(path) == normalized
        where:
        path                          | normalized
        './nested/../file.yaml'        | 'file.yaml'
        'nested\\file.yaml'           | 'nested/file.yaml'
        '.hidden/a-b_1.yaml'           | '.hidden/a-b_1.yaml'
    }

    @Unroll
    def 'rejects invalid relative path #path with its real origin'() {
        when:
        new ArtifactFinalizer().finish(ledger(1), [single(0, path)])
        then:
        def failure = thrown(ArtifactFinalizer.FinalizationFailure)
        failure.origins() == [ledger(1).contributions()[0].origin()]
        failure.cause instanceof IllegalArgumentException
        where:
        path << ['', '/', '/a', '../a', 'a/../../b', 'C:\\x', '\\\\server\\x', 'a//b', 'a/', '.',
                 'a b', 'a:b', 'NUL.yaml', 'a/COM1.txt', 'x.', 'a\u0000b', 'ö.yaml']
    }

    @Unroll
    def 'independent generic check reports equivalent and parent destinations #left and #right'() {
        given:
        def input = ledger(2)
        def snapshot = new ArtifactSnapshot([
            new Artifact(left, 'text/plain', 'left', [input.contributions()[0].origin()]),
            new Artifact(right, 'text/plain', 'right', [input.contributions()[1].origin()])], java.util.List.of())
        when:
        def report = ArtifactChecks.check(snapshot, [])
        then:
        !report.passed()
        report.findings()*.code() == ['DESTINATION_CONFLICT']
        report.findings()[0].locations()*.artifactPosition() == [0, 1]
        report.findings()[0].locations()*.origins().flatten() == input.contributions()*.origin()
        when:
        report.requireValid()
        then:
        def failure = thrown(ArtifactChecks.CheckFailure)
        failure.report() == report
        where:
        left                | right
        'a/../b.yaml'       | 'b.yaml'
        'a\\b.yaml'        | 'a/b.yaml'
        'OUT/B.yaml'        | 'out/b.YAML'
        'output'            | 'output/a.yaml'
    }

    def 'multiple destination conflicts retain pair order and every artifact origin'() {
        given:
        def origins = ledger(4).contributions()*.origin()
        def snapshot = new ArtifactSnapshot([
            new Artifact('OUT', 'text/plain', 'parent', [origins[0]]),
            new Artifact('out/a.yaml', 'text/plain', 'first', [origins[1]]),
            new Artifact('out/./a.YAML', 'text/plain', 'bundle', [origins[2], origins[3]])], java.util.List.of())
        when:
        def findings = ArtifactChecks.destinations(snapshot)
        then:
        findings*.code() == ['DESTINATION_CONFLICT'] * 3
        findings.collect { it.locations()*.artifactPosition() } == [[0, 1], [0, 2], [1, 2]]
        findings.collect { it.locations()*.origins() } == [
            [[origins[0]], [origins[1]]],
            [[origins[0]], [origins[2], origins[3]]],
            [[origins[1]], [origins[2], origins[3]]]]
    }

    def 'a finalizer rejects member destinations #left and #right'() {
        when:
        new ArtifactFinalizer().finish(ledger(2), [single(0, left), single(1, right)])

        then:
        def failure = thrown(ArtifactChecks.CheckFailure)
        failure.report().findings()*.code() == ['DESTINATION_CONFLICT']
        failure.report().findings()[0].locations()*.origins().flatten().size() == 2

        where:
        left     | right
        'a'      | './a'
        'Bundle' | 'bundle'
        'Bundle' | 'bundle/out.txt'
    }

    @Unroll
    def 'artifact rejects unsupported media type syntax #media'() {
        when:
        new Artifact('a', media, '', [])
        then:
        thrown(IllegalArgumentException)
        where:
        media << ['', 'yaml', 'text/plain; charset=utf-8', ' text/plain', 'text/']
    }

    def 'same explicitly contextual check accepts caller content and distinguishes unavailable from invalid'() {
        given:
        ArtifactChecks.Check<String> check = { snapshot, expected ->
            if (expected == null) return [new ArtifactChecks.Finding(ArtifactChecks.Status.UNCHECKABLE, 'CONTEXT', 'Missing expected content', [], null)]
            snapshot.artifacts().every { it.content() == expected } ? [] :
                [new ArtifactChecks.Finding(ArtifactChecks.Status.VIOLATION, 'VALUE', 'Content differs', [], null)]
        }
        def original = new ArtifactFinalizer().finish(ledger(1), [single(0, 'a')])
        def changed = new ArtifactSnapshot([new Artifact('a', 'text/plain', 'processed', original.artifacts()[0].origins())], java.util.List.of())

        expect:
        ArtifactChecks.check(original, [new ArtifactChecks.Request(check, 'text-0')]).passed()
        ArtifactChecks.check(changed, [new ArtifactChecks.Request(check, 'processed')]).passed()
        ArtifactChecks.check(changed, [new ArtifactChecks.Request(check, 'text-0')]).findings()*.status() == [ArtifactChecks.Status.VIOLATION]
        ArtifactChecks.check(changed, [new ArtifactChecks.Request(check, null)]).findings()*.status() == [ArtifactChecks.Status.UNCHECKABLE]
        changed.artifacts()[0].content() == 'processed'
    }

    def 'adapter exceptions retain original cause and bundle origins'() {
        given:
        def cause = new IllegalStateException('serializer failure')
        ArtifactFinalizer.BundleFormat broken = { throw cause }
        when:
        new ArtifactFinalizer().finish(ledger(2), [bundle('all', [0, 1], broken)])
        then:
        def failure = thrown(ArtifactFinalizer.FinalizationFailure)
        failure.cause.is(cause)
        !failure.message.contains('serializer failure')
        failure.origins() == ledger(2).contributions()*.origin()
    }
}
