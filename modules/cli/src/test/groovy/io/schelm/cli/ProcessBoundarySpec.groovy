// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli

import spock.lang.Specification
import spock.lang.TempDir
import java.util.concurrent.TimeUnit

class ProcessBoundarySpec extends Specification {
    @TempDir File temporary

    def 'real POSIX signals and terminal boundaries preserve complete output before publication'() {
        given:
        File script = new File(temporary, 'process-boundaries.py')
        script.bytes = getClass().getResourceAsStream('/process-boundaries.py').withCloseable { it.bytes }
        File output = new File(temporary, 'evidence.json')
        File errors = new File(temporary, 'errors.txt')

        when:
        def process = new ProcessBuilder(System.getenv('SCHELM_TARGETS_PYTHON') ?: 'python3', script.absolutePath,
                System.getProperty('schelm.cli.java'), System.getProperty('schelm.cli.jar'),
                System.getProperty('schelm.cli.fixtures'), new File(temporary, 'work').absolutePath)
                .redirectOutput(output).redirectError(errors).start()
        process.outputStream.close()
        boolean finished = process.waitFor(150, TimeUnit.SECONDS)
        if (!finished) {
            // Capture descendants before terminating Python, which otherwise reparents its active JVM.
            def children = process.toHandle().descendants().withCloseable { it.toList() }
            process.destroy()
            children.each { it.destroy() }
            if (!process.waitFor(5, TimeUnit.SECONDS)) process.destroyForcibly()
            children.findAll { it.alive }.each { it.destroyForcibly() }
            process.waitFor(5, TimeUnit.SECONDS)
        }

        then:
        assert finished : 'process boundary harness exceeded deadline: ' + errors.text
        assert process.exitValue() == 0 : errors.text
        output.text.contains('retrieval-SIGINT')
        output.text.contains('render-SIGINT')
        output.text.contains('render-SIGTERM')
        output.text.contains('PTY render --help')
        output.text.contains('terminal stdin render')
        println output.text
    }
}
