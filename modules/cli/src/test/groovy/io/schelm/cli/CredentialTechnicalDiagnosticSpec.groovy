// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli

import io.schelm.artifact.*
import java.nio.file.*
import java.nio.file.attribute.PosixFilePermissions
import spock.lang.TempDir
import io.schelm.distribution.CredentialFailure
import io.schelm.distribution.PackageVerificationException
import spock.lang.Specification

class CredentialTechnicalDiagnosticSpec extends Specification {
    @TempDir Path temporary
    private static final String USER = 'SYNTHETIC_USER_111', PASS = 'SYNTHETIC_PASSWORD_111:p'
    private static final List<String> CANARIES = [USER, PASS, USER + ':' + PASS,
            Base64.encoder.encodeToString((USER + ':' + PASS).bytes),
            'Basic ' + Base64.encoder.encodeToString((USER + ':' + PASS).bytes)]

    def 'credential ownership follows #shape graph without changing original identities'() {
        given:
        def raw = new IOException(CANARIES.join(' '))
        def suppressed = new IllegalArgumentException(CANARIES.join(' '))
        raw.addSuppressed(suppressed)
        def owned = new CredentialFailure(CredentialFailure.Kind.TRANSFER, raw)
        Throwable outer
        switch (shape) {
            case 'direct': outer = owned; break
            case 'nested': outer = new RuntimeException('ordinary wrapper', owned); break
            case 'copying': outer = new RuntimeException(raw.message, new java.util.concurrent.CompletionException(owned)); break
            case 'suppressed': outer = new IllegalStateException(raw.message); outer.addSuppressed(owned); break
            case 'cycle': outer = new RuntimeException(raw.message, owned); raw.initCause(outer); break
            case 'truncated':
                outer = owned
                140.times { outer = new RuntimeException(raw.message, outer) }
                break
        }
        def originalCause = outer.cause
        def originalSuppressed = outer.suppressed
        StringWriter text = new StringWriter()

        when:
        CredentialTechnicalDiagnostic.print(outer, new PrintWriter(text))

        then:
        CANARIES.every { !text.toString().contains(it) }
        text.toString().contains('owned messages omitted')
        text.toString().length() < 200_000
        outer.cause.is(originalCause) || (outer.cause == null && originalCause == null)
        outer.suppressed.toList() == originalSuppressed.toList()
        owned.cause.is(raw)
        raw.suppressed[0].is(suppressed)
        shape != 'truncated' || (text.toString().contains('graph truncated; all messages omitted') || text.toString().contains('technical output truncated; no raw fallback'))

        where:
        shape << ['direct', 'nested', 'copying', 'suppressed', 'cycle', 'truncated']
    }

    def 'sensitive subtree does not erase independent ordinary sibling diagnostic messages'() {
        given:
        def owned = new CredentialFailure(CredentialFailure.Kind.INPUT, new IOException(PASS))
        def outer = new RuntimeException(PASS, owned)
        outer.addSuppressed(new IllegalArgumentException('AUTHORED_CONVERTER_ADVICE'))
        StringWriter text = new StringWriter()

        when:
        CredentialTechnicalDiagnostic.print(outer, new PrintWriter(text))

        then:
        !text.toString().contains(PASS)
        text.toString().contains('AUTHORED_CONVERTER_ADVICE')
    }

    def 'ordinary technical diagnostics remain original including authored messages and JVM frame text'() {
        given:
        def ordinary = new IllegalArgumentException('AUTHORED_CONVERTER_ADVICE')
        ordinary.addSuppressed(new IOException('ORDINARY_SUPPRESSED_ADVICE'))
        StringWriter expected = new StringWriter()
        StringWriter actual = new StringWriter()
        ordinary.printStackTrace(new PrintWriter(expected))

        when:
        CredentialTechnicalDiagnostic.print(ordinary, new PrintWriter(actual))

        then:
        actual.toString() == expected.toString()
    }

    def 'actual publication #phase retains #expected precedence with credential #placement graph and safe technical details'() {
        given:
        Path output = temporary.resolve('output')
        Files.createDirectory(output)
        Files.writeString(output.resolve('old'), 'previous complete output')
        def publisher = phase == ArtifactPublisher.PublicationPhase.PROMOTE_STAGING
                ? FailingDirectoryPublisher.open(output, 2) : new ArtifactPublisher(output)
        if (phase == ArtifactPublisher.PublicationPhase.CLEANUP_BACKUP)
            Files.setPosixFilePermissions(output, PosixFilePermissions.fromString('r-x------'))
        ArtifactPublisher.FatalPublicationException fatal
        try {
            publisher.publish(new ArtifactSnapshot([new Artifact('new', 'text/plain', 'new complete output', [])], []), [])
            throw new AssertionError('Expected actual publication fault')
        } catch (ArtifactPublisher.FatalPublicationException caught) { fatal = caught }
        def raw = new IOException(CANARIES.join(' '))
        def marker = new CredentialFailure(CredentialFailure.Kind.TRANSFER, placement == 'cause' ? fatal : raw)
        Throwable outer
        if (placement == 'cause') {
            fatal.addSuppressed(raw)
            outer = new java.util.concurrent.CompletionException(new OperationFailure(OperationFailure.Stage.RESOLUTION, marker))
        }
        else {
            fatal.addSuppressed(marker)
            outer = new java.util.concurrent.CompletionException(new OperationFailure(OperationFailure.Stage.DESCRIPTOR, fatal))
        }
        StringWriter text = new StringWriter()

        when:
        int status = FailureDiagnostic.report(outer, new PrintWriter(text), true)

        then:
        status == expected
        text.toString().contains(expected == 20 ? 'destination may be absent' : 'new destination is complete; backup remains')
        CANARIES.every { !text.toString().contains(it) }
        placement == 'cause' ? marker.cause.is(fatal) : fatal.suppressed[0].is(marker)
        expected == 20 ? !Files.exists(output) : Files.readString(output.resolve('new')) == 'new complete output'
        Files.readString(temporary.resolve('.output.schelm-backup/old')) == 'previous complete output'

        cleanup:
        for (Path retained : [output, temporary.resolve('.output.schelm-backup')])
            if (Files.exists(retained)) Files.setPosixFilePermissions(retained, PosixFilePermissions.fromString('rwx------'))

        where:
        phase                                             | expected | placement
        ArtifactPublisher.PublicationPhase.PROMOTE_STAGING | 20       | 'cause'
        ArtifactPublisher.PublicationPhase.CLEANUP_BACKUP  | 21       | 'cause'
        ArtifactPublisher.PublicationPhase.PROMOTE_STAGING | 20       | 'suppressed'
        ArtifactPublisher.PublicationPhase.CLEANUP_BACKUP  | 21       | 'suppressed'
    }

    def 'verification ancestor copied messages remain owned in #phase with #shape graph and technical=#stacktrace'() {
        given:
        def raw = new IOException(CANARIES.join(' '))
        def marker = new CredentialFailure(CredentialFailure.Kind.TRANSFER, raw)
        def verification = new PackageVerificationException(raw.message, shape == 'primary' ? marker : new IOException('ordinary local IO'))
        if (shape == 'suppressed') verification.addSuppressed(marker)
        Throwable outer = new OperationFailure(phase, verification)
        if (shape == 'ancestor') outer = new CredentialFailure(CredentialFailure.Kind.TRANSFER, outer)
        def originalCause = outer.cause
        StringWriter text = new StringWriter()

        when:
        int status = FailureDiagnostic.report(outer, new PrintWriter(text), stacktrace)

        then:
        status == 11
        CANARIES.every { !text.toString().contains(it) }
        text.toString().contains('[' + phase.name() + ']')
        outer.cause.is(originalCause)
        marker.cause.is(raw)
        !stacktrace || text.toString().contains('owned messages omitted')

        where:
        [phase, shape, stacktrace] << [[OperationFailure.Stage.RESOLUTION, OperationFailure.Stage.LOCK],
                ['primary', 'suppressed', 'ancestor'], [false, true]].combinations()
    }

    def 'ordinary verification advice remains visible with an unrelated credential branch and technical=#stacktrace'() {
        given:
        def verification = new PackageVerificationException('NORMAL_VERIFICATION_ADVICE', new IOException('ordinary local IO'))
        def outer = new OperationFailure(OperationFailure.Stage.RESOLUTION, verification)
        if (sibling) outer.addSuppressed(new CredentialFailure(CredentialFailure.Kind.TRANSFER, new IOException(CANARIES.join(' '))))
        StringWriter text = new StringWriter()

        when:
        int status = FailureDiagnostic.report(outer, new PrintWriter(text), stacktrace)

        then:
        status == 11
        text.toString().contains('NORMAL_VERIFICATION_ADVICE')
        CANARIES.every { !text.toString().contains(it) }
        outer.cause.is(verification)

        where:
        [sibling, stacktrace] << [[false, true], [false, true]].combinations()
    }

    def 'uninspected credential ancestry never admits copied verification advice with technical=#stacktrace'() {
        given:
        Throwable cause = new CredentialFailure(CredentialFailure.Kind.TRANSFER, new IOException(CANARIES.join(' ')))
        140.times { cause = new java.util.concurrent.CompletionException(cause) }
        def verification = new PackageVerificationException(CANARIES.join(' '), cause)
        def outer = new OperationFailure(OperationFailure.Stage.RESOLUTION, verification)
        StringWriter text = new StringWriter()

        when:
        int status = FailureDiagnostic.report(outer, new PrintWriter(text), stacktrace)

        then:
        status == 6 // Primary classification remains bounded independently of diagnostic ownership.
        CANARIES.every { !text.toString().contains(it) }
        text.toString().contains('[RESOLUTION]')
        outer.cause.is(verification)

        where:
        stacktrace << [false, true]
    }

    def 'credential configuration and owned input use existing catalog'() {
        expect:
        ExitClassification.classify(new OperationFailure(OperationFailure.Stage.RESOLUTION,
                new CredentialFailure(kind, new IOException(PASS)))).status() == status

        where:
        kind                                 | status
        CredentialFailure.Kind.CONFIGURATION | ExitStatus.CONFIGURATION
        CredentialFailure.Kind.INPUT         | ExitStatus.INPUT
    }
}
