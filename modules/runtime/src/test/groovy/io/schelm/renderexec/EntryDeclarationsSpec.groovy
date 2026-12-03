// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderexec

import io.schelm.renderplan.*
import io.schelm.renderscript.*
import spock.lang.*
import java.nio.file.*

import static io.schelm.renderexec.RenderExecutionException.Phase.*

class EntryDeclarationsSpec extends Specification {
    @TempDir Path directory

    private PreparedPlan prepare(String... scripts) {
        def root = new InputRoot('selected', directory)
        def renderer = new GroovyScriptRenderer(getClass().classLoader, new TargetCatalog([]), [])
        def catalog = new RendererCatalog([new RendererCatalog.Registration('script', ['.render.groovy'], renderer)])
        def selections = scripts.indices.collect { int i ->
            String path = "entry-${i}.render.groovy"
            Files.writeString(directory.resolve(path), 'import io.schelm.renderexec.*\n' + scripts[i])
            new SourceSelection(root, path)
        }
        new RenderPlanner(catalog).plan(selections).prepare()
    }

    private static def run(PreparedPlan plan, Map supplied = [:]) {
        new RenderExecutor().execute(plan,
            [events: [], key: new RunKey('fixture/value', String), slots: new LinkedHashSet()] + supplied)
    }

    def 'all initializers run before declarations and each declaration is snapshotted as it returns'() {
        given:
        List<String> events = []
        InitTrace.events.set(events)
        def key = new RunKey('fixture/value', String)
        def slots = [key] as Set
        def plan = prepare("""
            @groovy.transform.Field final Object initializer = ${InitTrace.name.replace('$','.')}.add('first:init')
            Set<RunKey<?>> provides() { events << 'first:provides'; slots }
            Set<RunKey<?>> requires() { events << 'first:requires'; slots.clear(); [] as Set }
            events << 'first:body'
            assigned = 'private'
            shared.value(key, 'ready')
        """, """
            @groovy.transform.Field final Object initializer = ${InitTrace.name.replace('$','.')}.add('second:init')
            Set<RunKey<?>> provides() { events << 'second:provides'; [] as Set }
            Set<RunKey<?>> requires() {
                events << 'second:requires'
                assert model.is(expected)
                assert environment.is(expectedEnvironment)
                assert metadata.is(expectedMetadata)
                try { getShared(); assert false } catch (IllegalStateException unavailable) {}
                try { render(String) {}; assert false } catch (IllegalStateException unavailable) {}
                [key] as Set
            }
            events << 'second:body'
            assert !binding.hasVariable('assigned')
            assert shared.require(key) == 'ready'
        """)
        assert events.empty
        def expected = new Object()
        def environment = new Object()
        def metadata = new Object()

        when:
        run(plan, [events: events, key: key, slots: slots, model: expected, expected: expected,
            environment: environment, expectedEnvironment: environment, metadata: metadata, expectedMetadata: metadata])

        then:
        events == ['first:init', 'second:init', 'first:provides', 'first:requires',
                   'second:provides', 'second:requires', 'first:body', 'second:body']
        slots.empty

        cleanup:
        InitTrace.events.remove()
    }

    def 'invalid declared composition #scenario fails before any body'() {
        given:
        String provider = "Set<RunKey<?>> provides() { [key] as Set }; events << 'body'; shared.value(key, 'provided')"
        String consumer = "Set<RunKey<?>> requires() { [key] as Set }; events << 'body'"
        String undeclared = "events << 'body'; shared.value(key, 'undeclared')"
        String otherType = "Set<RunKey<?>> requires() { [new RunKey(key.name(), Integer)] as Set }; events << 'body'"
        List<String> scripts = switch (scenario) {
            case 'self' -> [provider + '\n' + consumer]
            case 'later' -> [consumer, provider]
            case 'missing' -> [consumer]
            case 'undeclared' -> [undeclared, consumer]
            case 'duplicate' -> [provider, provider]
            case 'wrong type' -> [provider, otherType]
        }
        def events = []

        when:
        run(prepare(*scripts), [events: events])

        then:
        def err = thrown(RenderExecutionException)
        err.phase() == DECLARATION
        err.entryPosition() == position
        err.source().relativePath() == "entry-${position}.render.groovy"
        err.rootPosition() == null
        err.cause.message.contains(reason)
        err.cause.producer()?.position() == producer
        events.empty

        where:
        scenario     | position | producer | reason
        'self'       | 0        | 0        | 'must precede'
        'later'      | 0        | 1        | 'must precede'
        'missing'    | 0        | null     | 'Missing declared provider'
        'undeclared' | 1        | null     | 'Missing declared provider'
        'duplicate'  | 1        | 0        | 'Duplicate declared provider'
        'wrong type' | 1        | 0        | 'different Class identity'
    }

    def 'invalid declaration #result is rejected before the body'() {
        when:
        run(prepare("Set<RunKey<?>> provides() { ${result} }; assert false"))
        then:
        def err = thrown(RenderExecutionException)
        err.phase() == DECLARATION
        err.cause.message.contains(reason)
        where:
        result                                     | reason
        'null'                                     | 'declaration set'
        '[null] as Set'                            | 'nonnull RunKey'
        "['key'] as Set"                           | 'nonnull RunKey'
        "[new RunKey('invalid', String)] as Set"    | 'qualified key'
        "[new RunKey('fixture/null', null)] as Set" | 'reference class'
        "[new RunKey('fixture/int', int)] as Set"   | 'reference class'
    }

    def 'promised registrations are mandatory and owned by the selected declaring entry'() {
        given:
        def provider = '''
            Set<RunKey<?>> provides() { [key] as Set }
            if (register) shared.lazy(key) { throw new AssertionError('unread lazy factory was invoked') }
        '''
        def plan = prepare(provider, 'assert true')
        when:
        run(plan, [register: false])

        then:
        def unregistered = thrown(RenderExecutionException)
        unregistered.phase() == SHARED
        unregistered.cause.message.contains('Promised value was not registered')
        unregistered.cause.producer().position() == 0

        when:
        def ledger = run(plan, [register: true])

        then:
        ledger.contributions().empty

        when:
        run(prepare("try { shared.value(key, 'seized') } catch (RenderExecutionException ignored) {}", provider),
            [register: true])

        then:
        def seized = thrown(RenderExecutionException)
        seized.phase() == SHARED
        seized.entryPosition() == 0
        seized.cause.producer().position() == 1
        seized.cause.message.contains('Only the declaring provider')
    }

    def 'constructor and declaration failures retain the authored cause and selected entry'() {
        given:
        def events = []
        def boom = new IOException('authored failure')
        InitTrace.problem.set(boom)
        def plan = prepare("events << 'earlier body'", source.replace('TRACE', InitTrace.name.replace('$','.')))
        when:
        run(plan, [events: events, boom: boom])
        then:
        def err = thrown(RenderExecutionException)
        err.phase() == phase
        err.entryPosition() == 1
        err.source().relativePath() == 'entry-1.render.groovy'
        err.rootPosition() == null
        err.cause.is(boom)
        events.empty
        cleanup:
        InitTrace.problem.remove()
        where:
        source                                                              | phase
        '@groovy.transform.Field Object initializer = TRACE.fail()'          | INSTANTIATION
        'Set<RunKey<?>> provides() { throw boom }'                           | DECLARATION
        'Set<RunKey<?>> requires() { throw boom }'                           | DECLARATION
    }

    def 'lazy demand uses active context and can depend on a value registered after its provider detached'() {
        given:
        def events = []
        def plan = prepare('''
            Set<RunKey<?>> provides() { [key] as Set }
            def dependency = new RunKey('fixture/later', String)
            shared.lazy(key) { active -> active.require(dependency) }
            retained.add(this)
        ''', '''
            shared.value(new RunKey('fixture/later', String), 'later')
        ''', '''
            Set<RunKey<?>> requires() { [key] as Set }
            events << shared.require(key)
            if (misuse) {
                try { retained.first().render(String) {} } catch (RenderExecutionException ignored) {}
                try { shared.require(new RunKey('fixture/missing', String)) } catch (RenderExecutionException ignored) {}
            }
        ''')
        def retained = []

        when:
        run(plan, [events: events, retained: retained, misuse: true])

        then:
        def err = thrown(RenderExecutionException)
        err.phase() == SHARED
        err.entryPosition() == 2
        err.cause.requester().position() == 0
        err.cause.message.contains('closed')
        events == ['later']

        when:
        retained.first().getShared()

        then:
        thrown(IllegalStateException)

        when:
        run(plan, [events: events, retained: retained, misuse: false])

        then:
        events == ['later', 'later']
        !retained[0].is(retained[1])
    }

    def 'a later recoverable body Error cannot replace the first latched catalog failure'() {
        given:
        def events = []
        def plan = prepare('''
            try { shared.require(key) } catch (RenderExecutionException first) { events << first }
            throw new IOError(new IOException('later body error'))
        ''')
        when:
        run(plan, [events: events])
        then:
        def err = thrown(RenderExecutionException)
        err.is(events.first())
        err.phase() == SHARED
        err.cause.message.contains('unregistered')
    }

    def 'matching binary names from independent Script loaders are different declaration classes'() {
        given:
        def plan = prepare('''
            class View {}
            Set<RunKey<?>> provides() { [new RunKey('fixture/view', View)] as Set }
            assert false
        ''', '''
            class View {}
            Set<RunKey<?>> requires() { [new RunKey('fixture/view', View)] as Set }
            assert false
        ''')
        when:
        run(plan)
        then:
        def err = thrown(RenderExecutionException)
        err.phase() == DECLARATION
        err.entryPosition() == 1
        err.cause.typeName() == 'View'
        err.cause.producer().position() == 0
    }

    static final class InitTrace {
        static final ThreadLocal<List<String>> events = new ThreadLocal<>()
        static final ThreadLocal<Throwable> problem = new ThreadLocal<>()
        static Object add(String item) { events.get().add(item) }
        static Object fail() { throw problem.get() }
    }
}
