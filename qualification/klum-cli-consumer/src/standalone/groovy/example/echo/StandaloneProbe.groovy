// SPDX-License-Identifier: Apache-2.0
package example.echo

import com.blackbuild.klum.cli.logging.ProcessLogging
import org.slf4j.LoggerFactory

import java.nio.charset.StandardCharsets
import java.util.logging.Logger

class StandaloneProbe {
    static void main(String[] ignored) {
        def globalOut = System.out
        def globalErr = System.err
        def stderr = new ByteArrayOutputStream()
        def sink = new PrintStream(stderr, true, StandardCharsets.UTF_8)
        def stdout = new StringWriter()

        new ProcessLogging(sink).withCloseable { logging ->
            def logger = LoggerFactory.getLogger('example.echo')
            logger.info('startup is quiet')
            logging.select('INFO')
            assert EchoCli.run(['echo', 'standalone', '--uppercase=true'] as String[],
                    new PrintWriter(stdout), new PrintWriter(sink), { [:] }, EchoCli::handler) == 0
            logger.info('SLF4J uses the selected sink')
            Logger.getLogger('example.echo').warning('JUL uses the selected sink')
        }
        sink.println('caller still owns this stream')
        assert stdout.toString().readLines() == ['STANDALONE']
        assert stderr.toString(StandardCharsets.UTF_8).readLines() == [
                'INFO SLF4J uses the selected sink',
                'WARN JUL uses the selected sink',
                'caller still owns this stream'
        ]
        assert System.out.is(globalOut) && System.err.is(globalErr)
        println 'Explicit logging installed one stderr sink and JUL bridge, then released its ownership'
    }
}
