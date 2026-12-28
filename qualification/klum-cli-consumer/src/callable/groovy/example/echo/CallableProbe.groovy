// SPDX-License-Identifier: Apache-2.0
package example.echo

import com.blackbuild.klum.cli.KlumCli

import java.security.MessageDigest
import java.util.function.Function
import java.util.function.Supplier
import java.util.logging.Handler
import java.util.logging.Logger

class CallableProbe {
    static void main(String[] ignored) {
        def origin = KlumCli.protectionDomain.codeSource.location.toURI()
        def jar = new File(origin)
        assert jar.isFile() && jar.name.endsWith('.jar')
        String digest = MessageDigest.getInstance('SHA-256').digest(jar.bytes).encodeHex().toString()
        assert digest == System.getProperty('klumCli.jarSha256')
        println "KlumCLI CodeSource ${origin}, SHA-256 ${digest}"

        def globalOut = System.out
        def globalErr = System.err
        def julRoot = Logger.getLogger('')
        Handler[] existingHandlers = julRoot.handlers
        // Complete the JDK's lazy default timezone setup before taking the host snapshot.
        TimeZone.getDefault()
        def properties = new TreeMap<>(System.properties)

        def stdout = new StringWriter()
        def stderr = new StringWriter()
        def out = new PrintWriter(stdout)
        def err = new PrintWriter(stderr)
        List<EchoRequest> allocated = []
        int configReads = 0
        Supplier<Map<String, ?>> config = { configReads++; [echo: [uppercase: true, suffixes: ['-config']]] }
        Function<EchoRequest, KlumCli.Handler> handlers = { request ->
            allocated << request
            EchoCli.handler(request)
        }

        assert EchoCli.run(['echo', '--help'] as String[], out, err, config, handlers) == 0
        assert stdout.toString().contains('Print messages in order.')
        assert stdout.toString().contains('--uppercase')
        assert stdout.toString().contains('Messages to print.')
        assert EchoCli.run(['--version'] as String[], out, err, config, handlers) == 0
        assert stdout.toString().contains('word-tool 1')
        assert allocated.empty && configReads == 0
        assert stderr.toString().empty

        stdout.buffer.setLength(0)
        assert EchoCli.run(['echo', 'hello', '-s', ' first', 'world', '--suffix= second', '-a', '--label='] as String[],
                out, err, config, handlers) == 0
        assert EchoCli.run(['echo', 'again', '--uppercase=false'] as String[], out, err, config, handlers) == 0
        assert stdout.toString().readLines() == ['HELLO WORLD first second', 'again-config']
        assert allocated.size() == 2 && configReads == 2
        assert allocated.first().class == EchoRequest
        assert allocated.first().messages == ['hello', 'world']
        assert allocated.first().suffixes == [' first', ' second']
        assert allocated.first().uppercase && allocated.first().label == ''
        assert !allocated.last().uppercase && allocated.last().label == null

        stdout.buffer.setLength(0)
        assert EchoCli.run(['echo', 'hi', '-s'] as String[], out, err, config, handlers) == 2
        assert EchoCli.run(['echo', 'hi', '-a=CONFIG_SECRET'] as String[], out, err, config, handlers) == 2
        assert configReads == 2
        assert EchoCli.run(['echo', '  '] as String[], out, err, config, handlers) == 2
        assert EchoCli.run(['echo', 'hi', '--label=allowed'] as String[], out, err,
                { [echo: [label: 'CONFIG_SECRET']] }, handlers) == 2
        assert EchoCli.run(['echo', 'hi'] as String[], out, err,
                { [echo: [unknown: 'CONFIG_SECRET']] }, handlers) == 2
        assert allocated.size() == 2
        assert stdout.toString().empty
        assert stderr.toString().readLines() == ['Invalid echo input; use --help'] * 5

        assert System.out.is(globalOut) && System.err.is(globalErr)
        assert julRoot.handlers.toList() == existingHandlers.toList()
        def propertyNames = properties.keySet() + System.properties.keySet()
        def changed = propertyNames.findAll { properties.get(it) != System.properties.get(it) }
        assert changed.empty
        assert Collections.list(KlumCli.classLoader.getResources(
                'META-INF/services/ch.qos.logback.classic.spi.Configurator')).empty
        println 'Callable help, version, typed command, config admission and host ownership passed'
    }
}
