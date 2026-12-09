// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderexec

import io.schelm.renderplan.*
import spock.lang.*
import java.nio.file.*

class RenderExecutorSpec extends Specification {
    @TempDir Path directory

    PreparedPlan prepare(FileRenderer renderer) {
        Files.writeString(directory.resolve('a.fixture'), 'captured')
        new RenderPlanner(new RendererCatalog([
            new RendererCatalog.Registration('fixture', ['.fixture'], renderer)
        ])).discover([new InputRoot('input', directory)]).prepare()
    }

    def 'JDK execution seam runs a non Groovy prepared unit and closes retained contexts'() {
        given:
        ExecutionContext retained
        def prepared = prepare({ input, preparation ->
            { bindings ->
                { ExecutionContext context ->
                    retained = context
                    assert context.entry().input().sha256() == input.sha256()
                    context.contribute(context.nextRoot(), 'fixture', [new ContributionContent('done', 'text/plain')])
                } as EntryExecution
            } as PreparedExecution
        } as FileRenderer)
        when:
        def ledger = new RenderExecutor().execute(prepared, [:])
        then:
        ledger.contributions()[0].output().content() == 'done'
        when:
        retained.contribute(0, 'late', [])
        then:
        thrown(IllegalStateException)
    }

    def 'closing an entry releases its invocation state while later entries still share it'() {
        given:
        Files.writeString(directory.resolve('b.fixture'), 'second')
        def state = [value: 'original']
        def stateField = ExecutionContext.getDeclaredField('invocationState')
        stateField.setAccessible(true)
        ExecutionContext first
        ExecutionContext second
        def prepared = prepare({ input, preparation ->
            { bindings ->
                { ExecutionContext context ->
                    assert context.invocationState().is(state)
                    if (input.source().relativePath() == 'a.fixture') {
                        first = context
                        context.invocationState().value = 'updated'
                    } else {
                        second = context
                        assert stateField.get(first) == null
                        assert context.invocationState().value == 'updated'
                    }
                } as EntryExecution
            } as PreparedExecution
        } as FileRenderer)

        when:
        new RenderExecutor().execute(prepared, [:], state)

        then:
        stateField.get(second) == null
        state == [value: 'updated']

        when:
        first.invocationState()

        then:
        def err = thrown(IllegalStateException)
        err.cause instanceof SharedValueException
        err.cause.message.contains('Entry access is closed')
    }

    def 'generic contributions follow allocated root order when completion order differs'() {
        given:
        def prepared = prepare({ input, preparation ->
            { bindings ->
                { ExecutionContext context ->
                    int outer = context.nextRoot()
                    int inner = context.nextRoot()
                    context.contribute(inner, 'inner', [new ContributionContent('second', 'text/plain')])
                    context.contribute(outer, 'outer', [new ContributionContent('first', 'text/plain')])
                } as EntryExecution
            } as PreparedExecution
        } as FileRenderer)
        expect:
        new RenderExecutor().execute(prepared, [:]).contributions()*.output()*.content() == ['first', 'second']
    }

    def 'preflight rejects a later preparation only unit before running earlier supported units'() {
        given:
        Files.writeString(directory.resolve('a.fixture'), 'first')
        Files.writeString(directory.resolve('b.fixture'), 'unsupported')
        def events = []
        FileRenderer renderer = { input, preparation ->
            if (input.source().relativePath() == 'b.fixture') return new FileRenderer.PreparedUnit() {}
            return { bindings ->
                { context -> events << 'executed' } as EntryExecution
            } as PreparedExecution
        } as FileRenderer
        def prepared = new RenderPlanner(new RendererCatalog([
            new RendererCatalog.Registration('fixture', ['.fixture'], renderer)
        ])).discover([new InputRoot('input', directory)]).prepare()
        when:
        new RenderExecutor().execute(prepared, [:])
        then:
        def failure = thrown(RenderExecutionException)
        events.empty
        failure.phase() == RenderExecutionException.Phase.EXECUTION
        failure.source().relativePath() == 'b.fixture'
        failure.entryPosition() == 1
        failure.cause.message.contains('PreparedExecution')
        !failure.message.contains('PreparedExecution')
    }

    def 'nonfatal linkage failure in a generic unit retains execution origin and cause'() {
        given:
        def linkage = new NoClassDefFoundError('missing generic unit dependency')
        def prepared = prepare({ input, preparation ->
            { bindings ->
                { context -> throw linkage } as EntryExecution
            } as PreparedExecution
        } as FileRenderer)
        when:
        new RenderExecutor().execute(prepared, [:])
        then:
        def failure = thrown(RenderExecutionException)
        failure.phase() == RenderExecutionException.Phase.EXECUTION
        failure.source().relativePath() == 'a.fixture'
        failure.entryPosition() == 0
        failure.rootPosition() == null
        failure.cause.is(linkage)
        !failure.message.contains('missing generic unit dependency')
    }

    def 'VM errors pass through unchanged'() {
        given:
        def fatal = new InternalError('simulated VM error')
        def prepared = prepare({ input, preparation ->
            { bindings ->
                { context -> throw fatal } as EntryExecution
            } as PreparedExecution
        } as FileRenderer)
        when:
        new RenderExecutor().execute(prepared, [:])
        then:
        def failure = thrown(InternalError)
        failure.is(fatal)
    }

    def 'preparation only unit fails with execution source and original cause'() {
        given:
        def prepared = prepare({ input, preparation -> new FileRenderer.PreparedUnit() {} } as FileRenderer)
        when:
        new RenderExecutor().execute(prepared, [:])
        then:
        def failure = thrown(RenderExecutionException)
        failure.phase() == RenderExecutionException.Phase.EXECUTION
        failure.source().relativePath() == 'a.fixture'
        failure.rootPosition() == null
        failure.cause instanceof IllegalArgumentException
        failure.cause.message.contains('PreparedExecution')
        !failure.message.contains('PreparedExecution')
    }
}
