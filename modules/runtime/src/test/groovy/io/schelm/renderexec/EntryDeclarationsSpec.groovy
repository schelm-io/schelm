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
            Files.writeString(directory.resolve(path), 'import io.schelm.renderscript.*\n' + scripts[i])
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
