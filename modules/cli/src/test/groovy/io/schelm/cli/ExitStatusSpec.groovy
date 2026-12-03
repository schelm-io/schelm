// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli

import io.schelm.artifact.*
import io.schelm.cli.invocation.InvocationCli
import spock.lang.Specification
import spock.lang.TempDir
import java.nio.file.Files
import java.util.concurrent.CompletionException
import java.util.concurrent.CancellationException

class ExitStatusSpec extends Specification {
    @TempDir File temporary

    def 'wrapped publication outcome beats stage interruption and suppressed cleanup without changing causes'() {
        given:
        def output = new File(temporary, 'output').toPath()
        Files.createDirectory(output)
        Files.writeString(output.resolve('old'), 'complete old output')
        def publisher = phase == ArtifactPublisher.PublicationPhase.PROMOTE_STAGING
                ? FailingDirectoryPublisher.open(output, 2) : new ArtifactPublisher(output)
        if (phase == ArtifactPublisher.PublicationPhase.CLEANUP_BACKUP)
            Files.setPosixFilePermissions(output, java.nio.file.attribute.PosixFilePermissions.fromString('r-x------'))
        ArtifactPublisher.FatalPublicationException fatal
        try {
            publisher.publish(new ArtifactSnapshot([new Artifact('new', 'text/plain', 'new complete output', [])], []), [])
            throw new AssertionError('Expected publication fault')
        } catch (ArtifactPublisher.FatalPublicationException caught) { fatal = caught }
        fatal.addSuppressed(new IllegalStateException('cleanup sentinel'))
        def interruption = new CancellationException('cancel sentinel')
        interruption.initCause(fatal)
        def wrapper = new CompletionException(new OperationFailure(OperationFailure.Stage.DESCRIPTOR, interruption))
        def stdout = new ByteArrayOutputStream(), stderr = new ByteArrayOutputStream()

        when:
        int code = SchelmCli.run(['resolve', '.'] as String[], new PrintStream(stdout), new PrintStream(stderr), [:],
                { selected -> { request, context -> throw wrapper } as InvocationCli.Handler })

        then:
        code == expected
        stdout.size() == 0
        stderr.toString('UTF-8').contains(advice)
        !stderr.toString('UTF-8').contains('cleanup sentinel')
        wrapper.cause.cause.is(interruption)
        interruption.cause.is(fatal)
        fatal.suppressed.length == 1
        Files.readString(temporary.toPath().resolve('.output.schelm-backup/old')) == 'complete old output'
        if (expected == 20) {
            assert !Files.exists(output)
            assert Files.readString(temporary.toPath().resolve('.output.schelm-staging/new')) == 'new complete output'
        } else {
            assert Files.readString(output.resolve('new')) == 'new complete output'
            assert !Files.exists(temporary.toPath().resolve('.output.schelm-staging'))
        }

        cleanup:
        for (path in [output, temporary.toPath().resolve('.output.schelm-backup')])
            if (Files.exists(path)) Files.setPosixFilePermissions(path, java.nio.file.attribute.PosixFilePermissions.fromString('rwx------'))

        where:
        phase                                                  | expected | advice
        ArtifactPublisher.PublicationPhase.PROMOTE_STAGING      | 20       | 'destination may be absent'
        ArtifactPublisher.PublicationPhase.CLEANUP_BACKUP       | 21       | 'new destination is complete; backup remains'
    }

    def 'unknown failures cannot acquire status from irrelevant cause or suppressed exception'() {
        given:
        def failure = new IllegalStateException('authored', new CancellationException())
        failure.addSuppressed(new OperationFailure(OperationFailure.Stage.OUTPUT, new IOException()))

        expect:
        ExitClassification.classify(failure).status() == ExitStatus.INTERNAL
    }

    def 'owned declared-input #kind context preserves cancellation classification and original cause'() {
        given:
        def cancellation = new CancellationException('cancelled')
        def failure = new io.schelm.runtime.DeclaredInputFailure(kind, 'catalog', new File(temporary, 'catalog.json'), cancellation)
        expect:
        ExitClassification.classify(failure).status() == ExitStatus.INTERRUPTED
        failure.cause.is(cancellation)
        where:
        kind << [io.schelm.runtime.DeclaredInputFailure.Kind.CONSTRUCTION,
                 io.schelm.runtime.DeclaredInputFailure.Kind.SOURCE_ACCESS]
    }

    def 'only owned source-access facts give INPUT status to a declared-input IOException'() {
        given:
        def original = new IOException('authored detail')
        def input = new io.schelm.runtime.DeclaredInputFailure(kind, 'catalog', new File(temporary,'catalog.json'), original)
        def failure = new io.schelm.runtime.ModelRenderFailure(
            io.schelm.runtime.ModelRenderFailure.Stage.DATA_INPUTS, [], [], input)
        expect:
        ExitClassification.classify(failure).status() == status
        input.cause.is(original)
        where:
        kind | status
        io.schelm.runtime.DeclaredInputFailure.Kind.CONSTRUCTION | ExitStatus.MODEL
        io.schelm.runtime.DeclaredInputFailure.Kind.SOURCE_ACCESS | ExitStatus.INPUT
    }

    def 'an unexpected programming exception within an owned phase keeps that phase status and original cause'() {
        given:
        def defect = new NullPointerException('SECRET_DEFECT')
        def failure = new OperationFailure(OperationFailure.Stage.RESOLUTION, defect)
        def stdout = new ByteArrayOutputStream(), stderr = new ByteArrayOutputStream()

        when:
        int code = SchelmCli.run(['resolve', '.'] as String[], new PrintStream(stdout), new PrintStream(stderr), [:],
                { selected -> { request, context -> throw failure } as InvocationCli.Handler })

        then:
        code == 6
        failure.cause.is(defect)
        ExitClassification.classify(failure).diagnostic().is(failure)
        stdout.size() == 0
        stderr.toString('UTF-8').contains('[RESOLUTION]')
        stderr.toString('UTF-8').contains('an implementation defect is also possible')
        !stderr.toString('UTF-8').contains('SECRET_DEFECT')
    }

    def 'generic IO prose and an irrelevant nested timeout cannot invent a network status'() {
        given:
        def failure = new OperationFailure(OperationFailure.Stage.RESOLUTION,
                new IOException('HTTP 401 timed out SECRET', new java.net.http.HttpTimeoutException('SECRET')))
        def stdout = new ByteArrayOutputStream(), stderr = new ByteArrayOutputStream()

        when:
        int code = SchelmCli.run(['resolve', '.'] as String[], new PrintStream(stdout), new PrintStream(stderr), [:],
                { selected -> { request, context -> throw failure } as InvocationCli.Handler })

        then:
        code == 11
        stdout.size() == 0
        stderr.toString('UTF-8').contains('[RESOLUTION]')
        !stderr.toString('UTF-8').contains('HTTP 401')
        !stderr.toString('UTF-8').contains('SECRET')
    }

    def 'cyclic and overdeep transparent causes stop at the documented bound'() {
        given:
        def interruption = new CancellationException()
        interruption.initCause(new OperationFailure(OperationFailure.Stage.DESCRIPTOR, interruption))
        Throwable deep = new CancellationException()
        20.times { deep = new CompletionException(deep) }

        expect:
        ExitClassification.classify(interruption).status() == ExitStatus.INTERRUPTED
        ExitClassification.classify(deep).status() == ExitStatus.INTERNAL
    }

    def 'cooperative interruption is distinct and leaves previous output intact'() {
        given:
        def output = new File(temporary, 'output')
        output.mkdir()
        new File(output, 'old').text = 'complete'
        def stdout = new ByteArrayOutputStream(), stderr = new ByteArrayOutputStream()

        when:
        int code = SchelmCli.run(['render', '.', '-e', 'test', '-o', output.path] as String[],
                new PrintStream(stdout), new PrintStream(stderr), [:], { selected ->
            new io.schelm.cli.invocation.RenderHandler({ checkout, environment ->
                throw new CompletionException(new CancellationException())
            }, new RenderOutputPolicy())
        })

        then:
        code == 12
        stdout.size() == 0
        stderr.toString('UTF-8').contains('Invocation interrupted')
        new File(output, 'old').text == 'complete'
        !new File(temporary, '.output.schelm-backup').exists()
    }
}
