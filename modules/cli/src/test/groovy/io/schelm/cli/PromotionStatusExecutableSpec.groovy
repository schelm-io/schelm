// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli

import spock.lang.Shared
import spock.lang.Specification
import spock.lang.TempDir
import java.nio.file.Files
import java.util.concurrent.TimeUnit

/** Real process controls use one immutable finished product, fresh destinations and JVMs per failure. */
class PromotionStatusExecutableSpec extends Specification {
    @Shared byte[] product
    @TempDir File temporary

    def setupSpec() {
        product = new File(System.getProperty('schelm.cli.fixtures'), 'worker/packages/worker-package-0.1.0-SNAPSHOT.zip').bytes
    }

    def 'promotion #problem returns #expected without changing source or publishing a destination'() {
        given:
        File source = new File(temporary, 'SECRET_SOURCE.zip')
        if (problem != 'missing source') source.bytes = product
        File destination = new File(temporary, problem == 'invalid suffix' ? 'SECRET_DESTINATION.txt' : 'SECRET_DESTINATION.zip')
        if (problem == 'existing destination') destination.text = 'previous complete archive'
        def permissions = source.exists() ? Files.getPosixFilePermissions(source.toPath()) : null
        if (problem == 'unreadable source') Files.setPosixFilePermissions(source.toPath(), [] as Set)
        File stdout = new File(temporary, 'stdout'), stderr = new File(temporary, 'stderr')

        when:
        def process = new ProcessBuilder(JourneyJava.command() + ['-jar', System.getProperty('schelm.cli.jar'),
                'promote', source.path, '--to-version', '1.2.0', '-o', destination.path])
                .redirectOutput(stdout).redirectError(stderr).start()
        process.outputStream.close()
        boolean completed = process.waitFor(30, TimeUnit.SECONDS)
        if (!completed) process.destroyForcibly()
        if (permissions != null) Files.setPosixFilePermissions(source.toPath(), permissions)

        then:
        completed
        process.exitValue() == expected
        stdout.length() == 0
        stderr.text.contains('[PROMOTION]')
        !stderr.text.contains('SECRET_')
        if (problem == 'existing destination') assert destination.text == 'previous complete archive'
        else assert !destination.exists()
        if (problem != 'missing source') assert source.bytes == product
        !temporary.list().any { it.startsWith('.schelm-promote-') }

        cleanup:
        if (permissions != null && source.exists()) Files.setPosixFilePermissions(source.toPath(), permissions)

        where:
        problem                | expected
        'invalid suffix'       | 3
        'existing destination' | 11
        'missing source'       | 4
        'unreadable source'    | 4
        'invalid transition'   | 6
    }
}
