// SPDX-License-Identifier: Apache-2.0
package example.echo

import com.blackbuild.klum.cli.KlumCli

import java.security.MessageDigest
import java.util.function.BiFunction
import java.util.function.Supplier
import java.util.logging.Handler
import java.util.logging.Logger

class CallableProbe {
    static void main(String[] ignored) {
        verifyOrigin(KlumCli, 'klumCli.jarSha256')
        verifyOrigin(EchoInvocation, 'echoSchema.jarSha256')
        verifyOrigin(EchoCli, 'echoLauncher.jarSha256')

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
        Supplier<Map<String, ?>> config = {
            configReads++
            [defaults: [:], echo: [uppercase: true, suffixes: ['-config']]]
        }
        BiFunction<String, EchoOperation, KlumCli.Handler> handlers = { command, request ->
            allocated << request
            EchoCli.handler(command, request)
        }

        assert EchoCli.run(['--help'] as String[], out, err, config, handlers) == 0
        assert stdout.toString().readLines().any { it.contains('inspect, verify') && it.contains('Inspect a target interactively.') }
        assert stdout.toString().readLines().any { it.contains('audit') && it.contains('Audit a target for compliance.') }
        assert helpFor('inspect', config, handlers) == helpFor('verify', config, handlers)
        assert helpFor('inspect', config, handlers).contains('Inspect a target interactively.')
        assert helpFor('inspect', config, handlers).contains('Select the target to inspect.')
        assert helpFor('audit', config, handlers).contains('Audit a target for compliance.')
        assert helpFor('status', config, handlers).contains('Show the effective workspace and return status 7.')
        assert EchoCli.run(['echo', '--help'] as String[], out, err, config, handlers) == 0
        assert stdout.toString().contains('Print messages in order.')
        assert stdout.toString().contains('--uppercase')
        assert stdout.toString().contains('Messages to print.')
        assert EchoCli.run(['--version'] as String[], out, err, config, handlers) == 0
        assert stdout.toString().contains('word-tool 1')
        assert allocated.empty && configReads == 0
        assert stderr.toString().empty

        stdout.buffer.setLength(0)
        assert EchoCli.run(['echo', 'hello', '-s', ' first', 'world', '--suffix= second', '-a', '--echo-label='] as String[],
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
        assert EchoCli.run(['echo', 'hi', '--echo-label=allowed'] as String[], out, err,
                { [defaults: [:], echo: [label: 'CONFIG_SECRET']] }, handlers) == 2
        assert EchoCli.run(['echo', 'hi'] as String[], out, err,
                { [defaults: [:], echo: [unknown: 'CONFIG_SECRET']] }, handlers) == 2
        assert allocated.size() == 2
        assert stdout.toString().empty
        assert stderr.toString().readLines() == ['Invalid word-tool input; use --help'] * 5

        assert System.out.is(globalOut) && System.err.is(globalErr)
        assert julRoot.handlers.toList() == existingHandlers.toList()
        def propertyNames = properties.keySet() + System.properties.keySet()
        def changed = propertyNames.findAll { properties.get(it) != System.properties.get(it) }
        assert changed.empty
        assert Collections.list(KlumCli.classLoader.getResources(
                'META-INF/services/ch.qos.logback.classic.spi.Configurator')).empty
        println 'Callable help, version, typed command, config admission and host ownership passed'
    }

    private static String helpFor(String command, Supplier<Map<String, ?>> config,
                                  BiFunction<String, EchoOperation, KlumCli.Handler> handlers) {
        def stdout = new StringWriter()
        def stderr = new StringWriter()
        assert EchoCli.run([command, '--help'] as String[], new PrintWriter(stdout), new PrintWriter(stderr),
                config, handlers) == 0
        assert stderr.toString().empty
        return stdout.toString()
    }

    private static void verifyOrigin(Class<?> type, String digestProperty) {
        def origin = type.protectionDomain.codeSource.location.toURI()
        def jar = new File(origin)
        assert jar.isFile() && jar.name.endsWith('.jar')
        String digest = MessageDigest.getInstance('SHA-256').digest(jar.bytes).encodeHex().toString()
        assert digest == System.getProperty(digestProperty)
        println "${type.simpleName} CodeSource ${origin}, SHA-256 ${digest}"
    }
}
