// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderscript

import io.schelm.renderexec.EntryExecution
import io.schelm.renderexec.ExecutionContext
import io.schelm.renderexec.PreparedExecution
import io.schelm.renderexec.RenderExecutionException
import io.schelm.renderexec.RenderExecutor
import io.schelm.renderexec.RunKey
import io.schelm.renderplan.FileRenderer
import io.schelm.renderplan.InputRoot
import io.schelm.renderplan.PreparedPlan
import io.schelm.renderplan.RenderPlanException
import io.schelm.renderplan.RenderPlanner
import io.schelm.renderplan.RendererCatalog
import io.schelm.renderplan.SourceSelection
import java.nio.file.Files
import java.nio.file.Path
import org.codehaus.groovy.control.MultipleCompilationErrorsException
import spock.lang.Specification
import spock.lang.TempDir

import static io.schelm.renderexec.RenderExecutionException.Phase.*

class ProvidesSpec extends Specification {
    @TempDir Path directory

    private PreparedPlan prepare(String script, RunKey<?> key = null, List<String> helpers = []) {
        def runtime = new GroovyScriptRenderer(getClass().classLoader, new TargetCatalog([]), helpers)
        def registrations = [new RendererCatalog.Registration('script', ['.render.groovy'], runtime)]
        def root = new InputRoot('selected', directory)
        Files.writeString(directory.resolve('entry.render.groovy'), 'import io.schelm.renderscript.Provides\n' + script)
        def entries = [new SourceSelection(root, 'entry.render.groovy')]
        if (key != null) {
            FileRenderer host = { entry, preparation ->
                return ({ bindings ->
                    new EntryExecution() {
                        @Override Set<RunKey<?>> requires() { [key] as Set }
                        @Override void execute(ExecutionContext context) {
                            bindings.events << context.shared().require(key)
                        }
                    }
                } as PreparedExecution)
            }
            registrations << new RendererCatalog.Registration('host', ['.host'], host)
            Files.writeString(directory.resolve('read.host'), '')
            entries << new SourceSelection(root, 'read.host')
        }
        new RenderPlanner(new RendererCatalog(registrations)).plan(entries).prepare()
    }

    def 'declares explicit and default keys before running the body'() {
        given:
        List events = []
        def plan = prepare('''
            events << 'body'
            @Provides(type = CharSequence) String title = 'heading'
            @Provides(KeyNames.COUNT) Integer count = 4
            class KeyNames {
                static final String COUNT = 'fixture/count'
            }
        ''')

        when:
        def entry = plan.entries().first().unit().instantiate([events: events])

        then:
        entry.provides() == [RunKey.forType(CharSequence), new RunKey('fixture/count', Integer)] as Set
        events.empty
    }

    def 'publishes a provided reference after an early return and authored finally'() {
        given:
        def sourceValue = ['value']
        List events = []
        def plan = prepare('''
            @Provides(value = 'fixture/items', type = List) ArrayList<String> items = sourceValue
            try {
                events << 'before return'
                return 42
            } finally {
                items.add('finally')
                events << 'finally'
            }
        ''', new RunKey('fixture/items', List))

        when:
        new RenderExecutor().execute(plan, [sourceValue: sourceValue, events: events])

        then:
        events == ['before return', 'finally', ['value', 'finally']]
        events.last().is(sourceValue)
    }

    def 'a matching name with a different contract class fails before the body'() {
        given:
        List events = []
        def plan = prepare('''
            events << 'body'
            @Provides(value = 'fixture/title', type = CharSequence) String title = 'heading'
        ''', new RunKey('fixture/title', String))

        when:
        new RenderExecutor().execute(plan, [events: events])

        then:
        def err = thrown(RenderExecutionException)
        err.phase() == DECLARATION
        err.cause.message.contains('different Class identity')
        events.empty
    }

    def 'does not try to publish a null local when an authored finally throws'() {
        given:
        def authored = new IOException('authored failure')
        List events = []
        def plan = prepare('''
            @Provides String output = null
            try {
                events << 'body'
                return
            } finally {
                throw authored
            }
        ''', RunKey.forType(String))

        when:
        new RenderExecutor().execute(plan, [authored: authored, events: events])

        then:
        def err = thrown(RenderExecutionException)
        err.phase() == SCRIPT
        err.cause.is(authored)
        events == ['body']
    }

    def 'successful bodies must provide a nonnull value even if no entry consumes it'() {
        given:
        List events = []
        def plan = prepare('''
            @Provides String output = null
            events << 'body completed'
        ''')

        when:
        new RenderExecutor().execute(plan, [events: events])

        then:
        def err = thrown(RenderExecutionException)
        err.phase() == SHARED
        err.cause.message.contains('Expected nonnull java.lang.String')
        events == ['body completed']
    }

    def 'an early return before the provided declaration leaves its promise unmet'() {
        given:
        def plan = prepare('''
            if (skip) return
            @Provides String output = 'available'
        ''')

        when:
        new RenderExecutor().execute(plan, [skip: true])

        then:
        def err = thrown(RenderExecutionException)
        err.phase() == SHARED
        err.cause.message.contains('Promised value was not registered')
    }

    def 'compiler rejects #scenario at the authored line'() {
        when:
        prepare(script)

        then:
        def error = thrown(RenderPlanException)
        error.cause instanceof MultipleCompilationErrorsException
        error.cause.message.contains(diagnostic)
        error.cause.message.contains("line ${line},")

        where:
        scenario               | script                                                                    | line | diagnostic
        'assignment'           | "@Provides String value = 'a'\nvalue = 'b'"                                 | 3    | 'declared final but is reassigned'
        'closure assignment'   | "@Provides String value = 'a'\ndef change = { value = 'b' }"                 | 3    | 'declared final but is reassigned'
        'conditional local'    | "if (true) { @Provides String value = 'a' }"                               | 2    | 'top-level RenderScript local'
        'method local'         | "void helper() { @Provides String value = 'a' }\nassert true"               | 2    | 'top-level RenderScript local'
        'unknown member'       | "@Provides(unknown = 'a') String value = 'a'"                              | 2    | 'is not part of the annotation Provides'
        'invalid name'         | "@Provides('short') String value = 'a'"                                      | 2    | 'Expected a qualified shared key name'
        'incompatible type'    | "@Provides(type = String) CharSequence value = 'a'"                          | 2    | 'is not assignable to shared contract java.lang.String'
        'primitive'            | "@Provides int value = 2"                                                   | 2    | 'require reference types'
        'dynamic local'        | "@Provides def value = 'a'"                                                 | 2    | 'single explicitly typed local'
        'missing initializer'  | "@Provides String value"                                                   | 2    | 'requires an initializer'
        'mixed declarations'   | "Set provides() { [] as Set }\n@Provides String value = 'a'"                | 3    | 'Cannot combine @Provides with authored'
    }

    def 'selected entry lowering does not rewrite a captured helper class'() {
        given:
        Files.writeString(directory.resolve('Helper.groovy'), '''
            import io.schelm.renderscript.Provides

            class Helper {
                static String display() {
                    @Provides String value = 'original'
                    value = 'revised'
                    value
                }
            }
        ''')
        List events = []
        def plan = prepare('events << Helper.display()', null, ['Helper.groovy'])

        when:
        new RenderExecutor().execute(plan, [events: events])

        then:
        events == ['revised']
    }
}
