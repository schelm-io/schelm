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
        Files.writeString(directory.resolve('entry.render.groovy'), 'import io.schelm.renderscript.*; import io.schelm.projection.Project\n' + script)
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
            @Requires(value = Requires.DEFAULT_NAME, type = ${contractName}.class) ${receiver} input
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

    def 'named mappings in #form switch both source kinds and leave the default-only instance independent'() {
        given:
        List events = []
        def first = new String('shared')
        def second = new String('binding')
        def replacement = new String('replacement')
        def key = RunKey.forType(String)
        Files.writeString(directory.resolve('PairView.groovy'), """
            import io.schelm.projection.Canvas
            import io.schelm.renderscript.FromBinding
            import io.schelm.renderscript.Requires

            @Canvas
            class PairView {
                @Requires String alternate
                @FromBinding('model') String message
            }
        """)
        def plan = prepare("""
            @Project PairView defaults
            @Project
            ${annotations}
            PairView reporting
            assert PairView.declaredConstructors[0].parameters.every { it.namePresent }
            assert PairView.declaredConstructors[0].parameters*.name == ['alternate', 'message']
            events.add(defaults)
            events.add(reporting)
        """, key, ['PairView.groovy'], true)

        when:
        new RenderExecutor().execute(plan, [value: first, model: second, replacement: replacement, events: events])

        then:
        events.size() == 3
        events[0] == 'load'
        events[1].alternate.is(first)
        events[1].message.is(second)
        events[2].alternate.is(replacement)
        events[2].message.is(first)

        where:
        form        | annotations
        'repeat'    | "@DonorSource(donor='alternate', binding='replacement')\n@DonorSource(donor='message', shared=Requires.DEFAULT_NAME)"
        'container' | "@DonorSources([@DonorSource(donor='alternate', binding='replacement'), @DonorSource(donor='message', shared=Requires.DEFAULT_NAME)])"
    }

    def 'only the effective Shared key is required and demand remains at the reached declaration'() {
        given:
        def key = new RunKey('fixture/reporting', String)
        def value = new String('report')
        def events = []
        def plan = prepare("""
            import io.schelm.projection.CanvasConstructor
            class View {
                CharSequence report
                String plain
                @CanvasConstructor
                View(@Requires('fixture/absent') CharSequence report, String plain) {
                    this.report = report
                    this.plain = plain
                }
            }

            events << 'body'
            if (skip) return
            @Project
            @DonorSource(donor='report', shared='fixture/reporting', type=String)
            @DonorSource(donor='plain', binding='model')
            View view
            events.add(view)
        """, key, [], true)
        def executor = new RenderExecutor()

        when:
        executor.execute(plan, [skip: true, model: 'model', value: value, events: events])
        executor.execute(plan, [skip: false, model: 'model', value: value, events: events])

        then:
        events.size() == 4
        events.take(3) == ['body', 'body', 'load']
        events.last().report.is(value)
        events.last().plain == 'model'
    }

    def 'switching source kinds bypasses both replaced defaults even when neither is available'() {
        given:
        List events = []
        def shared = new String('shared')
        def replacement = new String('replacement')
        def plan = prepare("""
            import io.schelm.projection.CanvasConstructor
            class View {
                String alternate
                String message
                @CanvasConstructor
                View(@Requires('fixture/absent') String alternate, @FromBinding('absent') String message) {
                    this.alternate = alternate
                    this.message = message
                }
            }

            @Project
            @DonorSource(donor='alternate', binding='replacement')
            @DonorSource(donor='message', shared=Requires.DEFAULT_NAME)
            View view
            events.add(view)
        """, RunKey.forType(String), [], true)

        when:
        new RenderExecutor().execute(plan, [value: shared, replacement: replacement, events: events])

        then:
        events.size() == 2
        events[0] == 'load'
        events[1].alternate.is(replacement)
        events[1].message.is(shared)
    }

    def 'a mapped Canvas local can publish and remains final'() {
        given:
        def events = []
        def plan = prepare("""
            import io.schelm.projection.CanvasConstructor
            class View {
                final String message
                @CanvasConstructor View(String message) { this.message = message }
            }
            @Project @Provides('fixture/view') @DonorSources(@DonorSource(donor='message', binding='model')) View view
            events.add(view)
        """)
        def key = plan.entries().first().unit().instantiate([model: 'model']).provides().first()

        when:
        new RenderExecutor().execute(plan, [events: events, model: 'model'])

        then:
        events*.message == ['model']
        key.name() == 'fixture/view'
        key.type().is(events[0].class)
    }

    def 'mapped projection preflight rejects #label before any Script body'() {
        given:
        List events = []
        def plan = prepare("""
            import io.schelm.projection.CanvasConstructor
            class View {
                @CanvasConstructor View(${parameters}) {}
            }
            events << 'body'
            @Project @DonorSource(${mapping}) View projected
        """)

        when:
        new RenderExecutor().execute(plan, [events: events, wrong: 42])

        then:
        def failure = thrown(RenderExecutionException)
        failure.phase() == DECLARATION
        failure.cause.message.contains("@Project local 'projected' at line")
        failure.cause.message.contains(diagnostic)
        events.empty

        where:
        label          | parameters                                                   | mapping                                                     | diagnostic
        'unknown name' | 'String message'                                             | "donor='missing', binding='wrong'"                           | "unknown Canvas donor 'missing' mapped to Binding 'wrong'"
        'wrong type'   | 'String message'                                             | "donor='message', shared='fixture/override', type=Integer"   | "donor 'message' of type java.lang.String cannot accept shared contract java.lang.Integer"
        'wrong Binding'| 'String message'                                             | "donor='message', binding='wrong'"                           | "donor 'message': Expected Binding variable 'wrong' of type java.lang.String"
        'missing Binding'| 'String message'                                           | "donor='message', binding='missing'"                         | "donor 'message': Expected Binding variable 'missing' of type java.lang.String"
        'missing Shared'| 'String message'                                            | "donor='message', shared='fixture/override'"                 | "donor 'message' from Shared 'fixture/override'"
        'conflict'     | "@FromBinding('model') @Requires String message"              | "donor='message', binding='wrong'"                           | "donor 'message' requires exactly one @FromBinding or @Requires (conflicting declared sources)"
        'unmapped'     | 'String message, String other'                               | "donor='message', binding='wrong'"                           | "donor 'other' requires exactly one @FromBinding or @Requires"
    }

    def 'mapped sites require real names while default-only sites can use the same unnamed constructor'() {
        given:
        def configuration = new org.codehaus.groovy.control.CompilerConfiguration()
        configuration.setParameters(false)
        def libraries = new GroovyClassLoader(getClass().classLoader, configuration)
        def type = libraries.parseClass("""
            import io.schelm.projection.CanvasConstructor
            import io.schelm.renderscript.FromBinding
            class UnnamedView {
                @CanvasConstructor UnnamedView(@FromBinding('model') String message) {}
            }
        """)
        assert !type.declaredConstructors[0].parameters[0].namePresent
        def renderer = new GroovyScriptRenderer(libraries, new TargetCatalog([]), [])
        def catalog = new RendererCatalog([new RendererCatalog.Registration('script', ['.render.groovy'], renderer)])
        def root = new InputRoot('selected', directory)
        def planner = new RenderPlanner(catalog)
        Files.writeString(directory.resolve('default.render.groovy'), """
            import io.schelm.projection.Project
            @Project UnnamedView view
            assert view != null
        """)
        Files.writeString(directory.resolve('mapped.render.groovy'), """
            import io.schelm.projection.Project
            import io.schelm.renderscript.DonorSource
            events << 'body'
            @Project @DonorSource(donor='arg0', binding='model') UnnamedView view
        """)
        def events = []
        def bindings = [model: 'model', events: events]
        def executor = new RenderExecutor()
        executor.execute(planner.plan([new SourceSelection(root, 'default.render.groovy')]).prepare(), bindings)

        when:
        executor.execute(planner.plan([new SourceSelection(root, 'mapped.render.groovy')]).prepare(), bindings)

        then:
        def failure = thrown(RenderExecutionException)
        failure.phase() == DECLARATION
        failure.cause.message.contains("@Project local 'view'")
        failure.cause.message.contains('requires JVM MethodParameters')
        failure.cause.message.contains('Requested donors: [arg0]')
        events.empty

        cleanup:
        libraries?.close()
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
        EmptyNamedCanvas | 'Expected a qualified key name'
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

    def 'the current entry cannot provide a Canvas donor at a #site site'() {
        given:
        def plan = prepare("""
            import io.schelm.projection.CanvasConstructor
            class View {
                @CanvasConstructor View(@Requires String value) {}
            }
            events << 'body'
            @Provides String value = 'provided'
            @Project ${mapping} View view
        """)
        def events = []

        when:
        new RenderExecutor().execute(plan, [events: events])

        then:
        def err = thrown(RenderExecutionException)
        err.phase() == DECLARATION
        err.cause.message.contains('Declared provider must precede its consumer')
        err.cause.message.contains("@Project local 'view'")
        err.cause.message.contains(donor)
        events.empty

        where:
        site      | mapping                                                     | donor
        'default' | ''                                                          | 'donor argument 1'
        'mapped'  | "@DonorSource(donor='value', shared=Requires.DEFAULT_NAME)"    | "donor 'value'"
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
        'missing donor'      | "@Project @DonorSource(binding='model') WideCanvas view" | 'requires a donor name' | 3 | 10
        'missing source'     | "@Project @DonorSource(donor='value') WideCanvas view" | 'requires exactly one explicit' | 3 | 10
        'both sources'       | "@Project @DonorSource(donor='value', binding='model', shared='fixture/key') WideCanvas view" | 'requires exactly one explicit' | 3 | 10
        'Binding type'       | "@Project @DonorSource(donor='value', binding='model', type=String) WideCanvas view" | "accepts 'type' only for a Shared source" | 3 | 60
        'malformed key'      | "@Project @DonorSource(donor='value', shared='key') WideCanvas view" | 'requires a qualified shared key name' | 3 | 45
        'empty Binding'      | "@Project @DonorSource(donor='value', binding='') WideCanvas view" | "expects a nonempty constant string for 'binding'" | 3 | 46
        'mixed form'         | "@Project @DonorSource(donor='value', binding='model') @DonorSources([@DonorSource(donor='other', binding='model')]) WideCanvas view" | 'or one @DonorSources container' | 3 | 55
        'duplicate donor'    | "@Project @DonorSource(donor='value', binding='model') @DonorSource(donor='value', shared='fixture/key') WideCanvas view" | 'duplicate @DonorSource mapping' | 3 | 55
        'no Project'         | "@DonorSource(donor='value', binding='model') WideCanvas view" | 'must annotate a top-level typed @Project RenderScript local' | 3 | 1
        'catch mapping'      | "try {} catch (@DonorSource(donor='value', binding='model') Exception e) {}" | 'must annotate a top-level typed @Project RenderScript local' | 3 | 15
        'catch alias'        | "try {} catch (@Mapped(donor='value', binding='model') IOException | RuntimeException e) {}\nimport io.schelm.renderscript.DonorSource as Mapped" | 'must annotate a top-level typed @Project RenderScript local' | 3 | 15
        'catch container'    | "try {} catch (@io.schelm.renderscript.DonorSources([]) Exception e) {}" | 'must annotate a top-level typed @Project RenderScript local' | 3 | 15
        'empty container'    | "@Project @DonorSources([]) WideCanvas view" | 'requires at least one @DonorSource annotation' | 3 | 10
        'unknown member'     | "@Project @DonorSource(donor='value', binding='model', ignored='value') WideCanvas view" | "does not accept member 'ignored'" | 3 | 63
        'nested mapping'     | "if (true) { @Project @DonorSource(donor='value', binding='model') WideCanvas view }" | 'must annotate a top-level typed @Project RenderScript local' | 3 | 22
        'mapped final'       | "@Project @Provides @DonorSource(donor='value', binding='model') WideCanvas view\nview = null" | 'declared final but is reassigned' | 4 | 1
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
    }

    static final class TrackedCanvas {
        final ModelInput model
        final String value

        @CanvasConstructor
        TrackedCanvas(@FromBinding('model') ModelInput model, @Requires String value) {
            this.model = model
            this.value = value
            model.events << 'construct'
        }
    }

    static final class BindingCanvas {
        final ModelInput model

        @CanvasConstructor
        BindingCanvas(@FromBinding('model') ModelInput model) {
            this.model = model
            model.events << 'construct'
            if (model.failure) throw model.failure
        }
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

    def 'ordinary catches and unrelated annotations retain their Groovy behavior'() {
        given:
        List events = []
        def plan = prepare("""
            try { throw new IOException('expected') }
            catch (@Deprecated final IOException e) {
                events << e.message
            }
        """)

        when:
        new RenderExecutor().execute(plan, [events: events])

        then:
        events == ['expected']
    }

    def 'selected entry lowering does not rewrite a captured helper class'() {
        given:
        Files.writeString(directory.resolve('Helper.groovy'), '''
            import io.schelm.renderscript.Provides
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
