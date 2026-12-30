// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli

import io.schelm.cli.invocation.*
import spock.lang.Specification
import spock.lang.TempDir

class CallableInvocationSpec extends Specification {
    @TempDir File temporary

    def 'real callable handlers resolve and render fresh completed Models without owning global streams or process exit'() {
        given:
        File fixture = new File(System.getProperty('schelm.cli.fixtures'), 'worker')
        File checkout = new File(temporary, 'callable checkout')
        checkout.mkdirs()
        ['packages', 'models'].each { name ->
            ResolvedFixture.copyTree(new File(fixture, name).toPath(), new File(checkout, name).toPath())
        }
        ResolvedFixture.copyConfig(fixture.toPath(), checkout.toPath())
        ResolvedFixture.copyPins(fixture.toPath(), checkout.toPath())
        List<Invocation> models = []
        List<Operation> requests = []
        List<InvocationCli.Handler> handlers = []
        def parser = new InvocationCli({ selected ->
            requests << selected
            def handler = selected instanceof ResolveInvocation ? new ResolveHandler(selected, { target -> GitOpsRenderer.resolve(target, null) })
                    : new RenderHandler(selected, GitOpsRenderer::renderTo, new RenderOutputPolicy())
            handlers << handler
            handler
        }, { models << it })
        def stdout = new StringWriter(), stderr = new StringWriter()
        def out = new PrintWriter(stdout), err = new PrintWriter(stderr)
        PrintStream originalOut = System.out, originalErr = System.err

        when:
        int resolved = parser.run(['resolve', checkout.path, '-e', 'test'] as String[], [:], out, err)
        String resolvedOutput = stdout.toString()
        byte[] lock = new File(checkout, 'locks/test/deployments/acme-worker.lock').bytes
        int test = parser.run(['-v', 'render', checkout.path, '-e', 'test'] as String[], [:], out, err)
        String testYaml = stdout.toString()
        stdout.buffer.setLength(0)
        int prod = parser.run(['render', '--checkout', checkout.path, '--deployment', 'acme-worker', '-e', 'prod'] as String[], [:], out, err)
        String prodYaml = stdout.toString()

        then:
        [resolved, test, prod] == [0, 0, 0]
        resolvedOutput.empty
        testYaml.startsWith('---\n') && testYaml.contains('test')
        prodYaml.startsWith('---\n') && prodYaml.contains('prod')
        testYaml != prodYaml
        models*.tool*.level == [DiagnosticLevel.INFO, DiagnosticLevel.DEBUG, DiagnosticLevel.INFO]
        requests[0].is(models[0].resolve)
        requests[1].is(models[1].render)
        requests[2].is(models[2].render)
        !requests[1].is(requests[2])
        handlers.collect { System.identityHashCode(it) }.toSet().size() == 3
        new File(checkout, 'locks/test/deployments/acme-worker.lock').bytes == lock
        System.out.is(originalOut)
        System.err.is(originalErr)
    }

    def 'repeated callable hosts leave embedding backend JUL handlers and global streams untouched'() {
        given:
        def context = (ch.qos.logback.classic.LoggerContext) org.slf4j.LoggerFactory.getILoggerFactory()
        def root = context.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME)
        def previousLevel = root.level
        def retained = new ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>()
        retained.name = 'callable-host-retained'
        retained.context = context
        retained.start()
        root.addAppender(retained)
        root.level = ch.qos.logback.classic.Level.WARN
        def jul = java.util.logging.Logger.getLogger('')
        def previousHandlers = jul.handlers.toList()
        def previousJulLevel = jul.level
        def originalOut = System.out, originalErr = System.err
        def seen = []
        def sinks = [new ByteArrayOutputStream(), new ByteArrayOutputStream()]

        when:
        def codes = [['-q'], ['-vv']].withIndex().collect { flags, index ->
            SchelmCli.run((flags + ['resolve', temporary.path]) as String[], new PrintStream(new ByteArrayOutputStream()),
                    new PrintStream(sinks[index]), [:], { selected -> new ResolveHandler(selected, { target -> seen << selected.invocation.tool.level; null }) })
        }

        then:
        codes == [0, 0]
        seen == [DiagnosticLevel.ERROR, DiagnosticLevel.TRACE]
        sinks[0].size() == 0
        sinks[1].size() == 0
        retained.list.empty // The embedding host retains WARN; callable invocation does not reset it.
        root.level == ch.qos.logback.classic.Level.WARN
        root.getAppender(retained.name).is(retained) || root.iteratorForAppenders().toList().contains(retained)
        jul.handlers.toList() == previousHandlers
        jul.level == previousJulLevel
        System.out.is(originalOut) && System.err.is(originalErr)

        cleanup:
        root.detachAppender(retained)
        retained.stop()
        root.level = previousLevel
    }

    def 'callable handler retains unexpected service failure identity through the adapter'() {
        given:
        def failure = new IllegalStateException('controlled failure')
        def parser = new InvocationCli({ selected -> new ResolveHandler(selected, { file -> throw failure }) })

        when:
        parser.run(['resolve', temporary.path] as String[], [:], new PrintWriter(new StringWriter()), new PrintWriter(new StringWriter()))

        then:
        def caught = thrown(IllegalStateException)
        caught.is(failure)
    }
}
