// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderscript

import io.schelm.projection.CanvasConstructor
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

    private PreparedPlan prepare(String script, RunKey<?> key = null, List<String> helpers = [], boolean lazyProvider = false) {
        def runtime = new GroovyScriptRenderer(getClass().classLoader, new TargetCatalog([]), helpers)
        def registrations = [new RendererCatalog.Registration('script', ['.render.groovy'], runtime)]
        def root = new InputRoot('selected', directory)
        Files.writeString(directory.resolve('entry.render.groovy'), 'import io.schelm.renderscript.*\n' + script)
        def entries = [new SourceSelection(root, 'entry.render.groovy')]
        if (key != null) {
            FileRenderer host = { entry, preparation ->
                return ({ bindings ->
                    new EntryExecution() {
                        @Override Set<RunKey<?>> provides() { lazyProvider ? [key] as Set : Set.of() }
                        @Override Set<RunKey<?>> requires() { lazyProvider ? Set.of() : [key] as Set }
                        @Override void execute(ExecutionContext context) {
                            if (lazyProvider) {
                                context.shared().lazy(key) {
                                    bindings.events << 'load'
                                    bindings.value
                                }
                            } else {
                                bindings.events << context.shared().require(key)
                            }
                        }
                    }
                } as PreparedExecution)
            }
            registrations << new RendererCatalog.Registration('host', ['.host'], host)
            Files.writeString(directory.resolve('read.host'), '')
            def hostEntry = new SourceSelection(root, 'read.host')
            if (lazyProvider) entries.addFirst(hostEntry)
            else entries.add(hostEntry)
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

    def 'generated capture dispatches to the final base helper'() {
        given:
        List events = []
        def plan = prepare('''
            abstract class CustomBase extends RenderScript {
                void stageProvidedValue(io.schelm.renderexec.RunKey key, String value) {
                    throw new AssertionError('authored base overload')
                }
            }
            @groovy.transform.BaseScript CustomBase selected
            void stageProvidedValue(io.schelm.renderexec.RunKey key, CharSequence value) {
                throw new AssertionError('authored Script overload')
            }
            @Requires String input
            @Provides('fixture/copy') String output = input
            events << output
        ''', RunKey.forType(String), [], true)

        when:
        new RenderExecutor().execute(plan, [value: 'actual', events: events])

        then:
        events == ['load', 'actual']
    }

    def 'an entry without declaration locals has empty metadata even with a custom base'() {
        given:
        List events = []
        def plan = prepare('''
            import io.schelm.renderexec.RunKey
            abstract class CustomBase extends RenderScript {
                protected Set<RunKey<?>> requiredSharedKeys() { [RunKey.forType(String)] as Set }
                protected Set<RunKey<?>> providedSharedKeys() { [RunKey.forType(Integer)] as Set }
            }
            @groovy.transform.BaseScript CustomBase selected
            events << 'body'
        ''')

        when:
        new RenderExecutor().execute(plan, [events: events])

        then:
        events == ['body']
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

    def 'a Script local reads the exact contract at its declaration and combines with Canvas donors'() {
        given:
        List events = []
        String value = new String('provided')
        def plan = prepare("""
            import ${WideCanvas.canonicalName}
            @Override
            protected Set<Class<?>> projectionTypes() { [WideCanvas] as Set }
            events << 'before local'
            @Requires(type = String) CharSequence result
            events << result
            events << project(WideCanvas).value
        """, RunKey.forType(String), [], true)

        when:
        new RenderExecutor().execute(plan, [value: value, events: events])

        then:
        events == ['before local', 'load', 'provided', 'provided']
        events[2].is(value)
        events[3].is(value)
    }

    def 'Script and Canvas accept #contractName into #receiver and preserve the original reference'() {
        given:
        List events = []
        def plan = prepare("""
            import ${canvas.canonicalName}
            @Override
            protected Set<Class<?>> projectionTypes() { [${canvas.simpleName}] as Set }
            @Requires(value = Requires.DEFAULT_NAME, type = ${contractName}.class) ${receiver} input
            events.add(input)
            events.add(project(${canvas.simpleName}).value)
        """, RunKey.forType(contract), [], true)

        when:
        new RenderExecutor().execute(plan, [value: value, events: events])

        then:
        events.size() == 3
        events.first() == 'load'
        events[1].is(value)
        events[2].is(value)

        where:
        canvas          | contract       | contractName   | receiver       | value
        WideCanvas      | String         | 'String'       | 'CharSequence' | new String('provided')
        InterfaceCanvas | CharSequence   | 'CharSequence' | 'Object'       | new StringBuilder('provided')
        ArrayCanvas     | String[].class | 'String[]'     | 'Object[]'     | ['provided'] as String[]
        ObjectCanvas    | String[].class | 'String[]'     | 'Object'       | ['provided'] as String[]
    }

    def 'Provides uses the type key for explicit sentinel and #testLabel'() {
        given:
        List events = []
        def plan = prepare("""
            @Provides(value = Requires.DEFAULT_NAME, type = ${contractName}.class) ${local} output = value
        """, RunKey.forType(contract))

        when:
        new RenderExecutor().execute(plan, [value: value, events: events])

        then:
        events.size() == 1
        events[0].is(value)

        where:
        testLabel                | contract        | contractName   | local          | value
        'class to interface'     | CharSequence    | 'CharSequence' | 'String'       | new String('provided')
        'interface to Object'    | Object          | 'Object'       | 'CharSequence' | new StringBuilder('provided')
        'array covariance'       | Object[].class  | 'Object[]'     | 'String[]'     | ['provided'] as String[]
        'array to Object'        | Object          | 'Object'       | 'String[]'     | ['provided'] as String[]
    }

    def 'an invalid Canvas donor #canvas.simpleName fails preflight before any Script body'() {
        given:
        List events = []
        def plan = prepare("""
            import ${canvas.canonicalName}
            @Override
            protected Set<Class<?>> projectionTypes() { [${canvas.simpleName}] as Set }
            events << 'body'
        """)

        when:
        new RenderExecutor().execute(plan, [events: events])

        then:
        def err = thrown(RenderExecutionException)
        err.phase() == DECLARATION
        err.cause.message.contains(diagnostic)
        events.empty

        where:
        canvas           | diagnostic
        NarrowCanvas     | 'of type java.lang.String cannot accept shared contract java.lang.CharSequence'
        EmptyNamedCanvas | 'Expected a qualified key name'
    }

    static final class WideCanvas {
        final CharSequence value
        @CanvasConstructor
        WideCanvas(@Requires(type = String) CharSequence value) { this.value = value }
    }

    static final class InterfaceCanvas {
        final Object value
        @CanvasConstructor
        InterfaceCanvas(@Requires(value = Requires.DEFAULT_NAME, type = CharSequence) Object value) { this.value = value }
    }

    static final class ArrayCanvas {
        final Object[] value
        @CanvasConstructor
        ArrayCanvas(@Requires(type = String[].class) Object[] value) { this.value = value }
    }

    static final class ObjectCanvas {
        final Object value
        @CanvasConstructor
        ObjectCanvas(@Requires(type = String[].class) Object value) { this.value = value }
    }

    static final class NarrowCanvas {
        @CanvasConstructor
        NarrowCanvas(@Requires(type = CharSequence) String value) {}
    }

    static final class EmptyNamedCanvas {
        @CanvasConstructor
        EmptyNamedCanvas(@Requires('') String value) {}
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
        'narrow Requires'      | "@Requires(type = CharSequence) String value"                               | 2    | 'cannot accept shared contract java.lang.CharSequence'
        'initialized Requires' | "@Requires String value = 'a'"                                              | 2    | 'must omit the initializer'
        'legacy Shared read'   | "this.shared.require(null)"                                                | 2    | 'instead of the Script shared-value API'
        'duplicate Provides'  | "@Provides @Provides('fixture/other') String value = 'a'"                   | 2    | 'only one declaration annotation'
        'Requires on Field'   | "@groovy.transform.Field @Requires String value"                           | 2    | 'top-level RenderScript local'
        'Requires parameter'  | "void helper(@Requires String value) {}\nassert true"                    | 2    | 'top-level RenderScript local'
        'Requires closure arg'| "def read = { @Requires String value -> value }"                             | 2    | 'top-level RenderScript local'
        'Requires loop arg'   | "for (@Requires String value in ['a']) {}"                                    | 2    | 'top-level RenderScript local'
        'manual generated API' | "super.stageProvidedValue(null, 'a')"                                      | 2    | 'instead of the Script shared-value API'
        'manual base API'     | "RenderScript.readRequiredValue(this, null)"                               | 2    | 'instead of the Script shared-value API'
        'empty required name' | "@Requires('') String value"                                                | 2    | 'Expected a qualified shared key name'
        'narrow provider array contract' | "@Provides(type = String[].class) Object[] value = null"            | 2    | 'is not assignable to shared contract'
        'invalid name'         | "@Provides('short') String value = 'a'"                                      | 2    | 'Expected a qualified shared key name'
        'incompatible type'    | "@Provides(type = String) CharSequence value = 'a'"                          | 2    | 'is not assignable to shared contract java.lang.String'
        'primitive'            | "@Provides int value = 2"                                                   | 2    | 'require reference types'
        'dynamic local'        | "@Provides def value = 'a'"                                                 | 2    | 'single explicitly typed local'
        'missing initializer'  | "@Provides String value"                                                   | 2    | 'requires an initializer'
        'mixed declarations'   | "Set provides() { [] as Set }\n@Provides String value = 'a'"                | 2    | 'instead of authored provides()'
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
