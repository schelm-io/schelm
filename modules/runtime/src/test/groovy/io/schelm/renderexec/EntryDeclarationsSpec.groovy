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
            Files.writeString(directory.resolve(path), 'import io.schelm.binding.*; import io.schelm.renderscript.*\n' + scripts[i])
            new SourceSelection(root, path)
        }
        new RenderPlanner(catalog).plan(selections).prepare()
    }

    private static def run(PreparedPlan plan, Map supplied = [:]) {
        new RenderExecutor().execute(plan,
            [events: []] + supplied)
    }

    def 'all Script initializers complete before the selected bodies run'() {
        given:
        List<String> events = []
        InitTrace.events.set(events)
        def plan = prepare("""
            @groovy.transform.Field final Object initializer = ${InitTrace.name.replace('$','.')}.add('first:init')
            events << 'first:body'
            assigned = 'private'
            @Provides String result = 'ready'
        """, """
            @groovy.transform.Field final Object initializer = ${InitTrace.name.replace('$','.')}.add('second:init')
            events << 'second:body'
            @Requires String result
            assert result == 'ready'
            assert !binding.hasVariable('assigned')
        """)

        when:
        run(plan, [events: events])

        then:
        events == ['first:init', 'second:init', 'first:body', 'second:body']

        cleanup:
        InitTrace.events.remove()
    }

    def 'invalid declared composition #scenario fails before any body'() {
        given:
        String provider = "@Provides('fixture/value') String output = 'provided'; events << 'body'"
        String consumer = "@Requires('fixture/value') String input; events << 'body'"
        String otherType = "@Requires('fixture/value') Integer input; events << 'body'"
        List<String> scripts = switch (scenario) {
            case 'self' -> [provider + '\n' + consumer]
            case 'later' -> [consumer, provider]
            case 'missing' -> [consumer]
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
        'duplicate'  | 1        | 0        | 'Duplicate declared provider'
        'wrong type' | 1        | 0        | 'different Class identity'
    }

    def 'prepared named and default values feed the first entry and fresh derived results'() {
        given:
        def events = []
        def plan = prepare('''
            @Requires('fixture/primary') CharSequence primary
            @Requires('fixture/archive') CharSequence archive
            @Requires Integer suffix
            @Provides('fixture/result') String result = primary.toString() + archive + suffix
            events << primary
            events << archive
        ''', '''
            @Requires('fixture/result') String result
            events << result
        ''')
        def primary = new StringBuilder('test-')
        def retention = new StringBuilder('archive-')
        def prod = new StringBuilder('prod-')

        when:
        [primary, prod, primary].each { store ->
            new RenderExecutor().execute(plan, [events: events], null, prepared(store, retention))
        }

        then:
        events == [primary, retention, 'test-archive-7', prod, retention, 'prod-archive-7',
                   primary, retention, 'test-archive-7']
        events[0].is(primary) && events[1].is(retention) && events[6].is(primary)
    }

    def 'prepared declaration conflicts and exact missing default fail before any body'() {
        given:
        def events = []
        def plan = prepare(script + '; events << "body"')

        when:
        new RenderExecutor().execute(plan, [events: events], null, prepared('one', 'two'))

        then:
        def err = thrown(RenderExecutionException)
        err.phase() == DECLARATION
        err.cause.message.contains(reason)
        events.empty

        where:
        script                                                            | reason
        '@Requires CharSequence other'                                    | 'Missing declared provider'
        "@Requires('fixture/primary') String other"                        | 'different Class identity'
        "@Provides('fixture/primary') CharSequence other = 'duplicate'"                   | 'Duplicate declared provider'
        '@Provides Integer other = 1'                                     | 'Duplicate declared provider'
    }

    def 'prepared and ordered publications can use the same name under distinct contracts'() {
        given:
        def events = []
        def values = new PreparedValues('ledger', 'LedgerPreparer', [
            value(new RunKey('shared', String), 'primary', 'string'),
            value(new RunKey('shared', Integer), 7, 'integer')
        ])
        def plan = prepare('''
            @Provides('shared') Long third = 41L
        ''', '''
            @Requires('shared') String first
            @Requires('shared') Integer second
            @Requires('shared') Long third
            events.addAll([first, second, third])
        ''')

        when:
        new RenderExecutor().execute(plan, [events: events], null, values)

        then:
        events == ['primary', 7, 41L]
    }

    def 'prepared values reject duplicate default and invalid objects at admission'() {
        when:
        new PreparedValues('ledger', 'LedgerPreparer', supplied)

        then:
        def failure = thrown(PreparedProvisionFailure)
        failure.reason().name() == reason
        failure.packageId() == 'ledger'
        failure.preparer() == 'LedgerPreparer'
        failure.declaration().relationship() == supplied.last().relationship()
        failure.declaration().contract() == supplied.last().key().type().name
        failure.conflicting()?.relationship() == (reason == 'DUPLICATE_KEY' ? 'first' : null)
        failure.conflicting()?.contract() == (reason == 'DUPLICATE_KEY' ? Integer.name : null)

        where:
        supplied                                                                        | reason
        [value(RunKey.forType(Integer), 1, 'first'), value(RunKey.forType(Integer), 2, 'second')] | 'DUPLICATE_KEY'
        [value(new RunKey('fixture/value', Integer), 1, 'first'),
         value(new RunKey('fixture/value', Integer), 2, 'second')]                       | 'DUPLICATE_KEY'
        [value(RunKey.forType(Integer), null, 'empty')]                                   | 'NULL_VALUE'
        [value(RunKey.forType(Integer), 'wrong', 'incompatible')]                         | 'INCOMPATIBLE_VALUE'
        [value(new RunKey('bad name', String), 'value', 'bad name')]                | 'INVALID_KEY'
    }

    private static PreparedValues.Value value(RunKey<?> key, Object value, String relationship) {
        new PreparedValues.Value(key, value, relationship)
    }

    private static PreparedValues prepared(CharSequence primary, CharSequence archive) {
        new PreparedValues('ledger', 'LedgerPreparer', [
            value(new RunKey('fixture/primary', CharSequence), primary, 'primary'),
            value(new RunKey('fixture/archive', CharSequence), archive, 'compliance/archive'),
            value(RunKey.forType(Integer), 7, 'suffix')
        ])
    }

    def 'a prepared contract with a matching binary name from another loader cannot satisfy a requirement'() {
        given:
        List events = []
        def plan = prepare('''
            class Inventory {}
            @Requires('fixture/inventory') Inventory input
            events << input
        ''')
        def loader = new GroovyClassLoader(getClass().classLoader)
        Class<?> other = loader.parseClass('class Inventory {}')
        def prepared = new PreparedValues('ledger', 'LedgerPreparer', [
            value(new RunKey('fixture/inventory', other), other.getConstructor().newInstance(), 'inventory')
        ])

        when:
        new RenderExecutor().execute(plan, [events: events], null, prepared)

        then:
        def err = thrown(RenderExecutionException)
        err.phase() == DECLARATION
        err.cause.message.contains('different Class identity')
        err.cause.producer() == new RenderExecutionException.PreparationOrigin('ledger', 'LedgerPreparer', 'inventory')
        events.empty

        cleanup:
        loader.close()
    }

    def 'constructor failure retains the authored cause and selected entry'() {
        given:
        def events = []
        def boom = new IOException('authored failure')
        InitTrace.problem.set(boom)
        String initializer = InitTrace.name.replace('$', '.')
        def plan = prepare("events << 'earlier body'",
            "@groovy.transform.Field Object initializer = ${initializer}.fail()")

        when:
        run(plan, [events: events])

        then:
        def err = thrown(RenderExecutionException)
        err.phase() == INSTANTIATION
        err.entryPosition() == 1
        err.source().relativePath() == 'entry-1.render.groovy'
        err.rootPosition() == null
        err.cause.is(boom)
        events.empty

        cleanup:
        InitTrace.problem.remove()
    }

    def 'matching binary names from independent Script loaders are different declaration classes'() {
        given:
        def plan = prepare('''
            class View {}
            @Provides('fixture/view') View view = new View()
            assert false
        ''', '''
            class View {}
            @Requires('fixture/view') View view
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
