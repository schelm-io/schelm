// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderexec

import io.schelm.renderplan.*
import io.schelm.renderscript.*
import spock.lang.*
import java.nio.file.*

import static io.schelm.renderexec.RenderExecutionException.Phase.DECLARATION
import static io.schelm.renderexec.RenderExecutionException.Phase.SHARED

class RunValuesSpec extends Specification {
    @TempDir Path directory

    private PreparedPlan prepare(List<Closure> bodies) {
        def catalog = new RendererCatalog([new RendererCatalog.Registration('test', ['.entry'],
            { input, preparation ->
                { bindings ->
                    { ExecutionContext context -> bodies[context.entryPosition()](context.shared(), context) } as EntryExecution
                } as PreparedExecution
            } as FileRenderer)])
        def root = new InputRoot('test-root', directory)
        new RenderPlanner(catalog).plan(bodies.indices.collect { int i ->
            Files.writeString(directory.resolve("${i}.entry"), 'source')
            new SourceSelection(root, "${i}.entry", 'test')
        }).prepare()
    }

    private static RunKey<String> stringKey(String name = 'test/text') { new RunKey<>(name, String) }

    def 'a shared value name requires multiple nonempty ASCII segments'() {
        expect:
        RunKey.isQualifiedName(name) == accepted

        where:
        name                       | accepted
        'Team-1/model.v2/item_3'    | true
        '1/2'                      | true
        'Team-1'                   | false
        '/model'                   | false
        'Team/model/'              | false
        'Team//model'              | false
        'Team/.model'              | false
        'Team/modél'               | false
        'Team/model '              | false
        null                       | false
    }

    def 'a reused prepared plan constructs values per run and observes earlier registration and mutation by identity'() {
        given:
        def events = []
        def escaped = []
        def text = stringKey()
        def eager = new RunKey<>('test/eager', Object)
        def lazy = new RunKey<>('test/lazy', Object)
        def exchange = new RunKey<>('test/exchange', List)
        def missed = new RunKey<>('test/unused', Object)
        def model = new RunKey<>('test/model', Object)
        def plan = prepare([
            { s, context ->
                s.value(model, context.bindings().model)
                s.eager(eager) { events << 'eager'; new Object() }
                s.lazy(lazy) { active -> events << 'lazy'; active.require(eager) }
                s.lazy(missed) { throw new AssertionError('unread') }
                s.value(exchange, [])
            },
            { s, context ->
                assert s.require(model).is(context.bindings().model)
                def product = new String('authored content')
                s.value(stringKey(), product)
                assert s.require(text).is(product)
                s.require(exchange).add(product)
                assert s.require(lazy).is(s.require(eager))
            },
            { s, context ->
                assert s.require(text).is(s.require(exchange).first())
                assert s.require(lazy).is(s.require(eager))
                escaped << [s.require(model), s.require(eager), s.require(exchange)]
                context.contribute(context.nextRoot(), 'fixture', [new ContributionContent(s.require(text), 'text/plain')])
                if (context.bindings().abort) throw new IllegalArgumentException('after registration')
            }])
        def a = new Object()
        def b = new Object()
        assert events.empty

        expect:
        new RenderExecutor().execute(plan, [model: a]).contributions()*.output()*.content() == ['authored content']

        when:
        new RenderExecutor().execute(plan, [model: b, abort: true])
        then:
        thrown(RenderExecutionException)

        when:
        def recovered = new RenderExecutor().execute(plan, [model: b])
        then:
        recovered.contributions()*.origin()*.entryPosition() == [2]
        events == ['eager', 'lazy'] * 3
        escaped[0][0].is(a)
        escaped[1][0].is(b)
        escaped[2][0].is(b)
        escaped.collect { it[1] }.toSet().size() == 3
        !escaped[1][2].is(escaped[2][2])
    }

    def 'invalid #operation latches before returning to authored code'() {
        given:
        def key = stringKey()
        def wrong = new RunKey<>('test/text', Integer)
        RenderExecutionException caught
        def plan = prepare([{ s, context ->
            try {
                switch (operation) {
                    case 'missing': s.require(key); break
                    case 'null key': s.require(null); break
                    case 'missing name': s.require(new RunKey<>(null, String)); break
                    case 'invalid name': s.value(stringKey('noNamespace'), 'ready'); break
                    case 'null type': s.value(new RunKey<>('test/null', null), 'ready'); break
                    case 'primitive': s.value(new RunKey<>('test/primitive', Integer.TYPE), 1); break
                    case 'null value': s.value(key, null); break
                    case 'raw value': s.value(key, 1); break
                    case 'null factory': s.lazy(key, null); break
                    case 'duplicate': s.value(key, 'ready'); s.value(key, 'again'); break
                    case 'duplicate wrong type': s.value(key, 'ready'); s.value(wrong, 1); break
                    case 'wrong read type': s.value(key, 'ready'); s.require(wrong); break
                }
            } catch (RenderExecutionException failure) {
                caught = failure
            }
            context.contribute(context.nextRoot(), 'fixture', [new ContributionContent('later', 'text/plain')])
        }, { s, context -> throw new AssertionError('late entry ran') }])
        when:
        new RenderExecutor().execute(plan, [:])
        then:
        def failure = thrown(RenderExecutionException)
        failure.is(caught)
        failure.phase() == SHARED
        failure.entryPosition() == 0
        failure.rootPosition() == null
        failure.cause instanceof SharedValueException
        failure.cause.message.contains(reason)
        where:
        operation                  | reason
        'missing'                  | 'unregistered'
        'null key'                 | 'qualified key'
        'missing name'             | 'qualified key'
        'invalid name'             | 'qualified key'
        'null type'                | 'reference class'
        'primitive'                | 'reference class'
        'null value'               | 'received null'
        'raw value'                | 'received java.lang.Integer'
        'null factory'             | 'Factory is null'
        'duplicate'                | 'Duplicate registration'
        'duplicate wrong type'     | 'Duplicate registration'
        'wrong read type'          | 'different Class identity'
    }

    def 'an ordinary entry cannot dynamically shadow a prepared provider'() {
        given:
        def key = stringKey()
        def prepared = new PreparedValues('ledger', 'LedgerPreparer', [
            PreparedValues.Value.of(key, 'original', 'archive')
        ])
        def plan = prepare([{ shared, context ->
            assert shared.require(key) == 'original'
            shared.value(key, 'replace')
        }])

        when:
        new RenderExecutor().execute(plan, [:], null, prepared)

        then:
        def failure = thrown(RenderExecutionException)
        failure.phase() == SHARED
        failure.entryPosition() == 0
        failure.cause.message.contains('Only the declaring provider')
        failure.cause.producer() == new RenderExecutionException.PreparationOrigin('ledger', 'LedgerPreparer', 'archive')
    }

    def 'factory #mode fails once and cannot recover after an inner or outer catch'() {
        given:
        def first = stringKey('test/first')
        def second = stringKey('test/second')
        def boom = new IOException('factory problem')
        def attempts = []
        Throwable caught
        def plan = prepare([{ s, context ->
            s.lazy(first) { active ->
                attempts << 'first'
                switch (mode) {
                    case 'direct': return active.require(first)
                    case 'indirect': return active.require(second)
                    case 'throw': throw boom
                    case 'null': return null
                    case 'wrong': return 2
                    case 'caught':
                        try { active.require(second) } catch (RenderExecutionException ignored) {}
                        return 'ignored result'
                }
            }
            if (mode == 'indirect') s.lazy(second) { active ->
                attempts << 'second'
                active.require(first)
            }
        }, { s, context ->
            try { s.require(first) } catch (RenderExecutionException failure) { caught = failure }
            try { s.require(first) } catch (RenderExecutionException failure) { assert failure.is(caught) }
            throw new IllegalArgumentException('later')
        }])
        when:
        new RenderExecutor().execute(plan, [:])
        then:
        def failure = thrown(RenderExecutionException)
        failure.is(caught)
        failure.phase() == SHARED
        failure.entryPosition() == 1
        failure.cause.message.contains(reason)
        attempts == (mode == 'indirect' ? ['first', 'second'] : ['first'])
        if (mode == 'throw') assert failure.cause.cause.is(boom)
        if (mode in ['direct', 'indirect']) {
            assert failure.cause.registration().position() == 0
            assert failure.cause.requester().position() == 1
            assert failure.cause.message.count('test/first') == 3
        }
        where:
        mode       | reason
        'direct'   | 'Recursive shared construction'
        'indirect' | 'test/second'
        'throw'    | 'Factory failed'
        'null'     | 'received null'
        'wrong'    | 'received java.lang.Integer'
        'caught'   | "'test/second'"
    }

    def 'a caught recoverable factory Error is latched even without another catalog call'() {
        given:
        def key = stringKey()
        def cause = new IOError(new IOException('authored I/O error'))
        def plan = prepare([{ s, context ->
            try {
                s.eager(key) { throw cause }
            } catch (RuntimeException | IOError ignored) {}
            context.contribute(context.nextRoot(), 'fixture', [new ContributionContent('later', 'text/plain')])
        }])
        when:
        new RenderExecutor().execute(plan, [:])
        then:
        def failure = thrown(RenderExecutionException)
        failure.phase() == SHARED
        failure.cause.operation() == 'eager'
        failure.cause.cause.is(cause)
    }

    def 'an eager factory registers before construction and an eager cycle is terminal'() {
        given:
        def key = stringKey()
        def calls = []
        def plan = prepare([{ s, context ->
            try {
                s.eager(key) { active ->
                    calls << 'eager'
                    active.require(key)
                }
            } catch (RenderExecutionException ignored) {}
            s.require(key)
        }])
        when:
        new RenderExecutor().execute(plan, [:])
        then:
        def failure = thrown(RenderExecutionException)
        failure.phase() == SHARED
        failure.cause.operation() == 'require'
        failure.cause.registration().is(failure.cause.requester())
        calls == ['eager']
    }

    def 'an earlier entry can register and read immediately but its later failure discards all output'() {
        given:
        def key = stringKey()
        def boom = new IllegalArgumentException('producer failed after registering')
        def calls = []
        def plan = prepare([{ s, context ->
            context.contribute(context.nextRoot(), 'fixture', [new ContributionContent('earlier', 'text/plain')])
        }, { s, context ->
            def value = new String('authored text')
            s.value(key, value)
            assert s.require(key).is(value)
            throw boom
        }, { s, context -> calls << 'unexpected reader' }])
        ContributionLedger result = null

        when:
        result = new RenderExecutor().execute(plan, [:])

        then:
        def failure = thrown(RenderExecutionException)
        failure.entryPosition() == 1
        failure.cause.is(boom)
        calls.empty
        result == null
    }

    def 'stale and off-thread access poisons only the currently open run without executing the factory'() {
        given:
        def key = stringKey()
        RunValues retained
        def attempted = []
        def plan = prepare([{ s, context ->
            retained = s
            s.lazy(key) { attempted << 'constructed'; 'ready' }
        }, { s, context ->
            if (context.bindings().threaded) {
                def results = []
                Thread.start { try { s.require(key) } catch (RuntimeException err) { results << err } }.join()
                assert results.first().cause.message.contains('execution thread')
            } else {
                try { retained.require(key) } catch (RenderExecutionException ignored) {}
            }
        }])
        when:
        new RenderExecutor().execute(plan, [threaded: threaded])
        then:
        def failure = thrown(RenderExecutionException)
        failure.phase() == SHARED
        failure.entryPosition() == 1
        attempted.empty

        when:
        retained.require(key)
        then:
        thrown(IllegalStateException)

        where:
        threaded << [false, true]
    }

    def 'a shared helper type name does not unify independently compiled Class identities'() {
        given:
        def source = new InputRoot('original', directory)
        Files.writeString(directory.resolve('Adhoc.groovy'), 'class Adhoc {}')
        Files.writeString(directory.resolve('first.render.groovy'), '''
            import io.schelm.renderscript.Provides
            @Provides('test/helper') Adhoc output = new Adhoc()
        ''')
        Files.writeString(directory.resolve('second.render.groovy'), '''
            import io.schelm.renderscript.Requires
            @Requires('test/helper') Adhoc input
        ''')
        def renderer = new GroovyScriptRenderer(getClass().classLoader, new TargetCatalog([]), ['Adhoc.groovy'])
        def planner = new RenderPlanner(new RendererCatalog([new RendererCatalog.Registration('script', ['.render.groovy'], renderer)]))
        def plan = planner.plan(['first', 'second'].collect { new SourceSelection(source, "${it}.render.groovy", 'script') }).prepare()
        when:
        new RenderExecutor().execute(plan, [:])
        then:
        def failure = thrown(RenderExecutionException)
        failure.phase() == DECLARATION
        failure.entryPosition() == 1
        failure.cause.typeName() == 'Adhoc'
        failure.cause.message.contains('different Class identity')
    }
}
