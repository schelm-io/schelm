// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderscript

import io.schelm.binding.Requires
import io.schelm.binding.BindingNames
import io.schelm.projection.Canvas
import io.schelm.projection.From
import io.schelm.projection.Donor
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
import io.schelm.renderscript.fixtures.DatabaseProvider
import io.schelm.renderscript.fixtures.DatabaseProvider.DatabaseDetails
import io.schelm.renderscript.fixtures.MisplacedRequiresCanvas
import java.nio.file.Files
import java.nio.file.Path
import org.codehaus.groovy.control.MultipleCompilationErrorsException
import spock.lang.Issue
import spock.lang.See
import spock.lang.Specification
import spock.lang.Tag
import spock.lang.TempDir

import static io.schelm.renderexec.RenderExecutionException.Phase.*

class ProvidesSpec extends Specification {
    @TempDir Path directory

    private PreparedPlan prepare(String script, RunKey<?> key = null, List<String> helpers = [], boolean lazyProvider = false) {
        def runtime = new GroovyScriptRenderer(getClass().classLoader, new TargetCatalog([]), helpers)
        def registrations = [new RendererCatalog.Registration('script', ['.render.groovy'], runtime)]
        def root = new InputRoot('selected', directory)
        Files.writeString(directory.resolve('entry.render.groovy'), 'import io.schelm.binding.*; import io.schelm.renderscript.*; import io.schelm.projection.Project\n' + script)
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

    @Tag('documentary')
    @See('https://github.com/schelm-io/schelm/blob/main/docs/contracts/script-package-renderer.md#provides-on-an-interface')
    @Issue('https://github.com/schelm-io/schelm/issues/112')
    def 'a selected projection publishes its interface getter after successful completion'() {
        given:
        List events = []
        DatabaseDetails details = { 'pg.test' } as DatabaseDetails
        def plan = prepare("""
            import ${DatabaseCanvas.canonicalName}
            @Project DatabaseCanvas database
            try {
                events << 'body'
                return
            } finally {
                events << 'finally'
                if (fail) throw new IllegalStateException('authored failure')
            }
        """, RunKey.forType(DatabaseDetails))

        when:
        new RenderExecutor().execute(plan, [source: new DatabaseInput(details, events), events: events, fail: false])

        then:
        events == ['body', 'finally', 'getter', details]
        events.last().is(details)

        when:
        events.clear()
        new RenderExecutor().execute(plan, [source: new DatabaseInput(details, events), events: events, fail: true])

        then:
        def failure = thrown(RenderExecutionException)
        failure.phase() == SCRIPT
        failure.cause.message == 'authored failure'
        events == ['body', 'finally']
    }

    def 'an explicit local and a projected getter cannot declare the same provider'() {
        given:
        List events = []
        DatabaseDetails details = { 'pg.test' } as DatabaseDetails
        def plan = prepare("""
            import ${DatabaseDetails.canonicalName}
            import ${DatabaseCanvas.canonicalName}
            events << 'body'
            @Provides DatabaseDetails explicit = source.details
            @Project DatabaseCanvas database
        """)

        when:
        new RenderExecutor().execute(plan, [source: new DatabaseInput(details, events), events: events])

        then:
        def failure = thrown(RenderExecutionException)
        failure.phase() == DECLARATION
        failure.cause.message.contains('Duplicate declared provider for ' + RunKey.forType(DatabaseDetails).name())
        events.empty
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
            events << 'before local'
            @Requires(type = String) CharSequence result
            events << result
            @Project WideCanvas projected
            events << projected.value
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
            @Requires(value = BindingNames.DEFAULT_NAME, type = ${contractName}.class) ${receiver} input
            events.add(input)
            @Project ${canvas.simpleName} projected
            events.add(projected.value)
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
            @Provides(value = BindingNames.DEFAULT_NAME, type = ${contractName}.class) ${local} output = value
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
            events << 'body'
            @Project ${canvas.simpleName} projected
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
        EmptyNamedCanvas | 'expected a qualified key name'
    }

    def 'a Requires annotation on a Script Canvas constructor parameter fails admission'() {
        given:
        List<String> events = []
        def plan = prepare("""
            import ${MisplacedRequiresCanvas.name}
            @Project MisplacedRequiresCanvas view
            events << 'body'
        """)

        when:
        new RenderExecutor().execute(plan, [source: 'from binding', events: events])

        then:
        def failure = thrown(RenderExecutionException)
        failure.phase() == DECLARATION
        failure.cause.message.contains('must declare @Requires on its Canvas donor field')
        events.empty
    }

    def 'each reached Canvas site constructs at its declaration from current references on every invocation'() {
        given:
        def plan = prepare("""
            import ${TrackedCanvas.canonicalName}
            events << 'before sites'
            if (skip) return
            @Project TrackedCanvas first
            events << first
            binding.setVariable('model', changedModel)
            @Project TrackedCanvas second
            events << second
            first = second
            assert first.is(second)
        """, RunKey.forType(String), [], true)
        def events = []
        def model = new ModelInput(events)
        def changedModel = new ModelInput(events)
        def value = new String('provided')
        def replayValue = new String('replayed')
        def executor = new RenderExecutor()

        when:
        executor.execute(plan, [events: events, model: model, changedModel: changedModel, value: value, skip: false])
        executor.execute(plan, [events: events, model: model, value: value, skip: true])
        executor.execute(plan, [events: events, model: model, changedModel: changedModel, value: replayValue, skip: false])

        then:
        events.findAll { it instanceof String } == [
            'before sites', 'load', 'construct', 'construct', 'before sites',
            'before sites', 'load', 'construct', 'construct'
        ]
        def views = events.findAll { it instanceof TrackedCanvas }
        views.size() == 4
        views.toSet().size() == 4
        views[0].is(events[3])
        events[4] == 'construct'
        views[0].model.is(model) && views[1].model.is(changedModel)
        views[2].model.is(model) && views[3].model.is(changedModel)
        views[0].value.is(value) && views[1].value.is(value)
        views[2].value.is(replayValue) && views[3].value.is(replayValue)
    }

    def 'projected and ordinary required keys both gate every body even behind an early return'() {
        given:
        def plan = prepare("""
            import ${WideCanvas.canonicalName}
            events << 'body'
            if (skip) return
            @Requires Integer count
            @Project WideCanvas view
        """, key, [], true)
        def events = []

        when:
        new RenderExecutor().execute(plan, [events: events, skip: true])

        then:
        def err = thrown(RenderExecutionException)
        err.phase() == DECLARATION
        err.cause.message.contains('Missing declared provider')
        err.cause.message.contains(missing.name)
        events.empty

        where:
        key                     | missing
        RunKey.forType(Integer) | String
        RunKey.forType(String)  | Integer
    }

    def 'the current entry cannot provide a Canvas donor for its own projected local'() {
        given:
        def plan = prepare("""
            import ${WideCanvas.canonicalName}
            events << 'body'
            @Provides String value = 'provided'
            @Project WideCanvas view
        """)
        def events = []

        when:
        new RenderExecutor().execute(plan, [events: events])

        then:
        def err = thrown(RenderExecutionException)
        err.phase() == DECLARATION
        err.cause.message.contains('Declared provider must precede its consumer')
        events.empty
    }

    def '#markers publishes the constructed reference only after the body succeeds'() {
        given:
        def events = []
        def model = new ModelInput(events)
        def plan = prepare("""
            import ${BindingCanvas.canonicalName}
            ${markers} BindingCanvas view
            events << view
            events << 'body completed'
        """, RunKey.forType(BindingCanvas))

        when:
        new RenderExecutor().execute(plan, [events: events, model: model])

        then:
        events.size() == 4
        events[0] == 'construct'
        events[1].model.is(model)
        events[2] == 'body completed'
        events[3].is(events[1])

        where:
        markers << ['@Project @Provides', '@Provides @Project']
    }

    def 'projected publication preserves failure and never reaches the consumer for #location'() {
        given:
        def authored = new IOException('authored failure')
        def events = []
        def plan = prepare("""
            import ${BindingCanvas.canonicalName}
            events << 'before construct'
            @Provides @Project BindingCanvas view
            throw authored
        """, RunKey.forType(BindingCanvas))
        def model = new ModelInput(events, location == 'constructor' ? authored : null)

        when:
        new RenderExecutor().execute(plan, [events: events, model: model, authored: authored])

        then:
        def err = thrown(RenderExecutionException)
        err.phase() == SCRIPT
        err.cause.is(authored)
        events == ['before construct', 'construct']

        where:
        location << ['constructor', 'body']
    }

    def 'skipping a projected provider leaves the promise unmet without construction'() {
        given:
        def events = []
        def plan = prepare("""
            import ${BindingCanvas.canonicalName}
            if (skip) return
            @Project @Provides BindingCanvas view
        """, RunKey.forType(BindingCanvas))

        when:
        new RenderExecutor().execute(plan, [skip: true, events: events, model: new ModelInput(events)])

        then:
        def err = thrown(RenderExecutionException)
        err.phase() == SHARED
        err.cause.message.contains('Promised value was not registered')
        events.empty
    }

    def 'compiler rejects #form at its authored source position'() {
        given:
        def header = "import ${WideCanvas.canonicalName}\n"

        when:
        prepare(header + declaration)

        then:
        def err = thrown(RenderPlanException)
        err.cause instanceof MultipleCompilationErrorsException
        err.cause.message.contains(diagnostic)
        err.cause.message.contains("line ${line}, column ${column}.")

        where:
        form                 | declaration                                              | diagnostic                                        | line | column
        'shorthand value'    | '@Project(String) WideCanvas view'                        | "does not accept member 'value'"                   | 3    | 10
        'explicit value'     | '@Project(value = String) WideCanvas view'                | "does not accept member 'value'"                   | 3    | 18
        'default value'      | '@Project(value = Project.Unset) WideCanvas view'         | "does not accept member 'value'"                   | 3    | 18
        'explicit with'      | '@Project(with = String) WideCanvas view'                 | "does not accept member 'with'"                    | 3    | 17
        'default with'       | '@Project(with = groovy.lang.Closure) WideCanvas view'    | "does not accept member 'with'"                    | 3    | 17
        'initialized'        | '@Project WideCanvas view = null'                         | 'must omit the initializer'                        | 3    | 1
        'dynamic'            | '@Project def view'                                       | 'requires a single explicitly typed local'         | 3    | 1
        'tuple'              | '@Project def (WideCanvas one, WideCanvas two) = []'       | 'requires a single explicitly typed local'         | 3    | 1
        'comma declaration'  | '@Project WideCanvas one, two'                            | 'requires a single explicitly typed local'         | 3    | 26
        'non-Canvas'         | '@Project String view'                                    | 'requires a Canvas local'                          | 3    | 1
        'Requires'           | '@Requires @Project WideCanvas view'                      | 'cannot combine @Project and @Requires'            | 3    | 1
        'nested'             | 'if (true) { @Project WideCanvas view }'                   | 'must annotate a top-level RenderScript local'     | 3    | 13
        'method'             | 'void helper() { @Project WideCanvas view }; assert true'  | 'must annotate a top-level RenderScript local'     | 3    | 17
        'loop variable'      | 'for (@Project WideCanvas view in []) {}'                | 'must annotate a top-level RenderScript local'     | 3    | 6
        'loop member'        | 'for (@Project(with = Closure) WideCanvas view in []) {}'| "does not accept member 'with'"                    | 3    | 22
        'reassigned provide' | '@Project @Provides WideCanvas view\nview = null'       | 'declared final but is reassigned'                 | 4    | 1
        'narrow publication' | '@Provides(type = String) @Project WideCanvas view'        | 'is not assignable to shared contract'              | 3    | 1
    }

    static final class ModelInput {
        final List events
        final IOException failure

        ModelInput(List events, IOException failure = null) {
            this.events = events
            this.failure = failure
        }

        boolean construct(boolean canFail) {
            events << 'construct'
            if (canFail && failure) throw failure
            true
        }
    }

    static final class DatabaseInput {
        final DatabaseDetails details
        final List events

        DatabaseInput(DatabaseDetails details, List events) {
            this.details = details
            this.events = events
        }
    }

    @Canvas
    static final class DatabaseCanvas implements DatabaseProvider {
        @FromBinding('source') DatabaseInput source

        @Override DatabaseDetails getDatabaseDetails() {
            source.events << 'getter'
            source.details
        }
    }

    @Canvas
    static final class TrackedCanvas {
        @FromBinding('model') ModelInput model
        @Donor @Requires String value

        @From({ model.construct(false) })
        boolean constructed
    }

    @Canvas
    static final class BindingCanvas {
        @FromBinding('model') ModelInput model

        @From({ model.construct(true) })
        boolean constructed
    }

    @Canvas
    static final class WideCanvas {
        @Donor @Requires(type = String) CharSequence value
    }

    @Canvas
    static final class InterfaceCanvas {
        @Donor @Requires(value = BindingNames.DEFAULT_NAME, type = CharSequence) Object value
    }

    @Canvas
    static final class ArrayCanvas {
        @Donor @Requires(type = String[].class) Object[] value
    }

    @Canvas
    static final class ObjectCanvas {
        @Donor @Requires(type = String[].class) Object value
    }

    @Canvas
    static final class NarrowCanvas {
        @Donor @Requires(type = CharSequence) String value
    }

    @Canvas
    static final class EmptyNamedCanvas {
        @Donor @Requires('') String value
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
        'dynamic Requires'     | "@Requires(from = 'key') String value"                                              | 2    | 'require a static key'
        'dynamic Provides'     | "@Provides(from = 'keys') String value = 'a'"                                      | 2    | 'require a static key'
        'empty required name' | "@Requires('') String value"                                                | 2    | 'Expected a qualified shared key name'
        'narrow provider array contract' | "@Provides(type = String[].class) Object[] value = null"            | 2    | 'is not assignable to shared contract'
        'invalid name'         | "@Provides('bad key') String value = 'a'"                                      | 2    | 'Expected a qualified shared key name'
        'incompatible type'    | "@Provides(type = String) CharSequence value = 'a'"                          | 2    | 'is not assignable to shared contract java.lang.String'
        'primitive'            | "@Provides int value = 2"                                                   | 2    | 'require reference types'
        'dynamic local'        | "@Provides def value = 'a'"                                                 | 2    | 'single explicitly typed local'
        'missing initializer'  | "@Provides String value"                                                   | 2    | 'requires an initializer'
        'mixed declarations'   | "Set provides() { [] as Set }\n@Provides String value = 'a'"                | 2    | 'instead of authored provides()'
    }

    def 'selected entry lowering does not rewrite a captured helper class'() {
        given:
        Files.writeString(directory.resolve('Helper.groovy'), '''
            import io.schelm.binding.Provides
            import io.schelm.projection.Project

            class Helper {
                static String display() {
                    @Project String ordinary
                    assert ordinary == null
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
