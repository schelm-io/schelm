// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderscript

import io.schelm.renderexec.*
import io.schelm.renderplan.*
import io.schelm.renderscript.fixtures.*
import spock.lang.*
import java.nio.file.*
import static io.schelm.renderexec.RenderExecutionException.Phase.*

class GroovyScriptRendererSpec extends Specification {
    @TempDir Path directory
    def setup() { Trace.events.clear() }

    Path write(String name, String code) {
        def file = directory.resolve(name)
        Files.createDirectories(file.parent)
        Files.writeString(file, code)
    }
    void script(String name, String code) {
        write(name + '.render.groovy', 'import io.schelm.renderscript.fixtures.*\n' + code)
    }
    static ContributionContent text(String content) { new ContributionContent(content, 'text/plain') }
    TargetCatalog targets(Closure backend = null) {
        new TargetCatalog([
            new TargetCatalog.Registration(Target, { body -> Target.Create.With(body) },
                backend ?: { Target t -> [text(t.value), text(t.derived)] }),
            new TargetCatalog.Registration(Child, { body -> Child.Create.With(body) },
                { Child t -> [text(t.value)] })
        ])
    }
    RenderPlan plan(TargetCatalog catalog = targets(), List<String> dependencies = []) {
        def frontend = new GroovyScriptRenderer(getClass().classLoader, catalog, dependencies)
        new RenderPlanner(new RendererCatalog([
            new RendererCatalog.Registration('groovy-script', ['.render.groovy'], frontend)
        ])).discover([new InputRoot('checkout', directory)])
    }
    ContributionLedger run(PreparedPlan plan, Map values = [:]) { new RenderExecutor().execute(plan, values) }

    def 'Java host invokes generated public factory and ordinary script source alias'() {
        given:
        script('one', 'SourceInput source = model\nrender(Target) { value source.name }\nreturn "ignored"')
        def source = SourceInput.Create.With(name: 'input')
        when:
        def ledger = JavaRenderHost.render(directory, source)
        then:
        ledger.contributions()*.output()*.content() == ['input']
        Trace.events == ['create', 'apply:input']
        source.name == 'input'
    }

    def 'many heterogeneous roots use real DELEGATE_ONLY builders and lexical typed map and local class projections'() {
        given:
        script('many', '''
            class View { String name }
            SourceInput source = model
            assert source.is(expected)
            def projected = [name: source.name]
            View view = new View(name: projected.name)
            for (int i in 0..<4) {
                render(Target) {
                    assert resolveStrategy == Closure.DELEGATE_ONLY
                    assert delegate.class.name.endsWith('$Builder')
                    if (i % 2 == 0) {
                        if (view.name) value "${view.name}:even:$i"
                        else value 'unused'
                    } else value "${projected.name}:odd:$i"
                    child {
                        assert resolveStrategy == Closure.DELEGATE_ONLY
                        for (n in [1, 2]) { if (n == 2) value source.name }
                    }
                }
            }
            render(Child) { value view.name }
            return [unexpected: 'ignored']
        ''')
        def source = SourceInput.Create.With(name: 'input')
        def prepared = plan().prepare()
        when:
        def ledger = run(prepared, [model: source, expected: source])
        then:
        ledger.contributions()*.output()*.content() == [
            'input:even:0', 'INPUT:EVEN:0', 'input:odd:1', 'INPUT:ODD:1',
            'input:even:2', 'INPUT:EVEN:2', 'input:odd:3', 'INPUT:ODD:3', 'input']
        source.name == 'input'
        ledger.contributions()*.origin()*.rootPosition() == [0,0,1,1,2,2,3,3,4]
        ledger.contributions()*.origin()*.contributionPosition() == [0,1,0,1,0,1,0,1,0]
        ledger.contributions()[-1].origin().targetType() == Child.name
        Trace.events.size() == 8
    }

    TargetCatalog assignmentCatalog() {
        new TargetCatalog([
            new TargetCatalog.Registration(AssignmentTarget, { body -> AssignmentTarget.Create.With(body) },
                { AssignmentTarget target -> [text("description=${target.description}".toString()), text(groovy.json.JsonOutput.toJson(target.stored))] })
        ])
    }

    def 'm.3 assignment policy #strategy forwards #argument or preserves the seeded render target'() {
        given:
        script('assignment', '''
            def policy = com.blackbuild.klum.ast.AssignmentStrategy.valueOf(strategy)
            String supplied = argument
            render(AssignmentTarget) {
                description 'seed'
                annotations([seed: 'value'])
                assert delegate.class.getMethod('annotations', com.blackbuild.klum.ast.AssignmentStrategy, Map).returnType == Void.TYPE
                assert description(policy, supplied) == supplied
                annotations(policy, supplied == null ? null : [:])
            }
        ''')

        when:
        def ledger = run(plan(assignmentCatalog()).prepare(), [strategy: strategy, argument: argument])

        then:
        ledger.contributions()*.output()*.content() == expected

        where:
        strategy             | argument | expected
        'SKIP_NULL'          | null     | ['description=seed', '{"seed":"value"}']
        'SKIP_NULL'          | ''       | ['description=', '{}']
        'SKIP_NULL_OR_NEUTRAL' | null     | ['description=seed', '{"seed":"value"}']
        'SKIP_NULL_OR_NEUTRAL' | ''       | ['description=seed', '{"seed":"value"}']
        'SET'                | ''       | ['description=', '{}']
    }

    def 'm.3 explicit SET overrides a receiver policy and ordinary assignment resumes after the scope'() {
        given:
        script('scoped', '''
            import com.blackbuild.klum.ast.AssignmentStrategy
            render(AssignmentTarget) {
                description 'seed'
                annotations([seed: 'value'])
                withAssignmentPolicy(AssignmentStrategy.SKIP_NULL_OR_NEUTRAL) {
                    assert description('') == ''
                    annotations([:])
                }
            }
            render(AssignmentTarget) {
                description 'seed'
                annotations([seed: 'value'])
                withAssignmentPolicy(AssignmentStrategy.SKIP_NULL_OR_NEUTRAL) {
                    description(AssignmentStrategy.SET, '')
                    annotations(AssignmentStrategy.SET, [:])
                }
            }
            render(AssignmentTarget) {
                description 'seed'
                annotations([seed: 'value'])
                withAssignmentPolicy(AssignmentStrategy.SKIP_NULL_OR_NEUTRAL) {
                    description ''
                    annotations([:])
                }
                description ''
                annotations([after: 'scope'])
            }
        ''')

        expect:
        run(plan(assignmentCatalog()).prepare()).contributions()*.output()*.content() ==
            ['description=seed', '{"seed":"value"}', 'description=', '{}', 'description=', '{"after":"scope"}']
    }

    def 'm.3 SET still reaches authored Map validation in the render factory'() {
        given:
        script('invalid-assignment', '''
            import com.blackbuild.klum.ast.AssignmentStrategy
            render(AssignmentTarget) {
                description 'seed'
                annotations(AssignmentStrategy.SET, [forbidden: 'entry'])
            }
        ''')

        when:
        run(plan(assignmentCatalog()).prepare())

        then:
        def failure = thrown(RenderExecutionException)
        failure.phase() == FACTORY
        chain(failure).any { it.message?.contains('Assignment fixture requires a non-null Map without forbidden keys') }
    }

    def 'conditional typed render with #condition uses Script truth and preserves root order and identities'() {
        given:
        script('conditional', '''
            def body = {
                Trace.events << 'conditional body'
                value 'conditional'
            }
            submitted << body
            Target result = renderIf(condition, Target, body)
            assert (condition ? result.is(rendered[0]) : result == null)
            render(Child) { value 'following' }
        ''')
        def submitted = []
        def received = []
        def rendered = []
        def catalog = new TargetCatalog([
            new TargetCatalog.Registration(Target, { body ->
                received << body
                Target.Create.With(body)
            }, { Target target ->
                rendered << target
                [text(target.value)]
            }),
            new TargetCatalog.Registration(Child, { Child.Create.With(it) }, { Child child -> [text(child.value)] })
        ])

        when:
        def ledger = run(plan(catalog).prepare(), [condition: condition, submitted: submitted, rendered: rendered])

        then:
        received.size() == (emits ? 1 : 0)
        !emits || received[0].is(submitted[0])
        rendered.size() == (emits ? 1 : 0)
        Trace.events.count('conditional body') == (emits ? 1 : 0)
        ledger.contributions()*.output()*.content() == (emits ? ['conditional', 'following'] : ['following'])
        ledger.contributions()*.origin()*.rootPosition() == (emits ? [0, 1] : [0])

        where:
        condition      | emits
        true           | true
        false          | false
        null           | false
        [:]            | false
        [key: 'value'] | true
    }

    def 'projection declarations reject a marked public constructor accompanied by a private constructor'() {
        given:
        script('invalid-projection', """
            import io.schelm.projection.CanvasConstructor
            import io.schelm.projection.Project
            import io.schelm.renderscript.FromBinding

            class OverloadedView {
                @CanvasConstructor
                OverloadedView(@FromBinding('model') String donor) {}

                private OverloadedView() {}
            }

            @Project OverloadedView view
            Trace.events << 'body executed'
        """)

        when:
        run(plan().prepare(), [model: 'original'])

        then:
        def failure = thrown(RenderExecutionException)
        failure.phase() == DECLARATION
        failure.cause.message.contains('OverloadedView requires one public @CanvasConstructor with donors')
        Trace.events.empty
    }

    def 'ordinary caller Maps pass directly by identity and remain unchanged'() {
        given:
        script('map', """
            Map source = model
            assert source.is(expected)
            render(Child) { value source.name }
        """)
        def source = [name: 'ordinary', unchanged: [0, false, null]]
        def before = new LinkedHashMap(source)
        when:
        def ledger = run(plan().prepare(), [model: source, expected: source])
        then:
        ledger.contributions()*.output()*.content() == ['ordinary']
        source == before
    }

    def 'empty plan and scripts with zero roots return empty ledger and ignore return values'() {
        expect:
        run(plan().prepare()).contributions().empty
        when:
        script('zero', 'for (v in []) { render(Target) { value v } }; return new Object()')
        then:
        run(plan().prepare()).contributions().empty
        Trace.events.empty
    }

    def 'entries run in prepared order with immutable finished output and full origin'() {
        given:
        script('b', "render(Child) { value 'second' }")
        script('a', "render(Target) { value 'first' }")
        def prepared = plan().prepare()
        when:
        def ledger = run(prepared)
        then:
        ledger.contributions()*.output()*.content() == ['first', 'FIRST', 'second']
        ledger.contributions()*.output()*.mediaType() == ['text/plain'] * 3
        ledger.contributions()*.origin()*.entryPosition() == [0, 0, 1]
        ledger.contributions()*.origin()*.source() == [prepared.entries()[0].input().source()] * 2 + [prepared.entries()[1].input().source()]
        ledger.contributions()*.origin()*.rendererId() == ['groovy-script'] * 3
        ledger.contributions()[0].origin().source().root().id() == 'checkout'
        when:
        ledger.contributions().clear()
        then:
        thrown(UnsupportedOperationException)
    }

    def 'independent root inside a Builder retains normal Klum rejection and the innermost root frame'() {
        given:
        script('nested', """
            render(Target) {
                this.render(Child) { value 'inner' }
                value 'outer'
            }
        """)
        when:
        run(plan().prepare())
        then:
        def failure = thrown(RenderExecutionException)
        failure.phase() == FACTORY
        failure.rootPosition() == 1
        failure.targetType() == Child.name
        chain(failure).any { it.message?.contains('Cannot start an independent DSL Object factory') }
    }

    def 'scripts and binding namespaces are fresh for every entry and repeated run with source identity preserved'() {
        given:
        script('a', '''
            assert !binding.hasVariable('assigned')
            assigned = 1
            def localOnly = 'secret'
            seen.add(this)
            assert model.is(expected)
            render(Child) { value localOnly }
        ''')
        script('b', '''
            assert !binding.hasVariable('assigned')
            assert !binding.hasVariable('localOnly')
            assigned = 2
            seen.add(this)
            SourceInput source = model
            render(Child) { value source.name }
        ''')
        def source = SourceInput.Create.With(name: 'input')
        def seen = []
        def values = [model: source, expected: source, seen: seen]
        def prepared = plan().prepare()
        expect:
        run(prepared, values).contributions()*.output()*.content() == ['secret', 'input']
        run(prepared, values).contributions()*.output()*.content() == ['secret', 'input']
        seen.size() == 4
        seen.toSet().size() == 4
        seen.every { !(it instanceof groovy.util.DelegatingScript) }
        !values.containsKey('assigned')
        source.name == 'input'
    }

    def 'captured entries and declared class dependencies survive edit deletion and repeated execution'() {
        given:
        write('helpers/Names.groovy', "package local; class Names { static String name() { 'captured' } }")
        script('entry', 'render(Child) { value local.Names.name() }')
        def selected = plan(targets(), ['helpers/Names.groovy'])
        def prepared = selected.prepare()
        when:
        write('helpers/Names.groovy', "package local; class Names { static String name() { 'edited' } }")
        script('entry', "render(Child) { value 'edited entry' }")
        then:
        run(prepared).contributions()*.output()*.content() == ['captured']
        run(selected.prepare()).contributions()*.output()*.content() == ['edited entry']
        when:
        Files.delete(directory.resolve('helpers/Names.groovy'))
        Files.delete(directory.resolve('entry.render.groovy'))
        then:
        run(prepared).contributions()*.output()*.content() == ['captured']
        prepared.entries()[0].dependencies().size() == 1
    }

    def 'captured helper classes resolve by name only during execution after preparation and repeat without source files'() {
        given:
        write('helpers/Deferred.groovy', """
            package captured
            import io.schelm.renderscript.fixtures.Trace
            class Deferred {
                static { Trace.events << 'helper initialized' }
                String value() { new Detail().value() }
            }
            class Later {
                static { Trace.events << 'later helper initialized' }
                String value() { 'later captured helper' }
            }
        """)
        write('helpers/Detail.groovy', """
            package captured
            import io.schelm.renderscript.fixtures.Trace
            class Detail {
                static { Trace.events << 'detail initialized' }
                String value() { 'captured helper' }
            }
        """)
        script('deferred', '''
            // No compile-time class reference: choose the helper only when this Script runs.
            def helper = this.class.classLoader.loadClass(helperName).getDeclaredConstructor().newInstance()
            String projected = helper.value()
            render(Child) { value projected }
        ''')
        def prepared = plan(targets(), ['helpers/Deferred.groovy', 'helpers/Detail.groovy']).prepare()
        assert Trace.events.empty
        write('helpers/Deferred.groovy', 'invalid edited helper')
        Files.delete(directory.resolve('helpers/Deferred.groovy'))
        Files.delete(directory.resolve('helpers/Detail.groovy'))
        Files.delete(directory.resolve('deferred.render.groovy'))
        expect:
        run(prepared, [helperName: 'captured.Deferred']).contributions()*.output()*.content() == ['captured helper']
        run(prepared, [helperName: 'captured.Later']).contributions()*.output()*.content() == ['later captured helper']
        run(prepared, [helperName: 'captured.Deferred']).contributions()*.output()*.content() == ['captured helper']
        Trace.events == ['helper initialized', 'detail initialized', 'later helper initialized']
    }

    @Unroll
    def 'nonfatal linkage failures retain #phase context'() {
        given:
        def linkage = new NoClassDefFoundError('missing runtime dependency')
        def catalog = new TargetCatalog([new TargetCatalog.Registration(Child,
            { body -> if (phase == FACTORY) throw linkage; Child.Create.With(body) },
            { Child child -> if (phase == BACKEND) throw linkage; [text(child.value)] })])
        script('linkage', phase == SCRIPT ? 'throw injectedFailure' : "render(Child) { value 'ready' }")
        ContributionLedger released = null
        when:
        released = run(plan(catalog).prepare(), [injectedFailure: linkage])
        then:
        def failure = thrown(RenderExecutionException)
        released == null
        failure.phase() == phase
        failure.source().relativePath() == 'linkage.render.groovy'
        failure.rendererId() == 'groovy-script'
        failure.entryPosition() == 0
        failure.rootPosition() == root
        failure.targetType() == targetType
        failure.cause.is(linkage)
        where:
        phase   | root | targetType
        SCRIPT  | null | null
        FACTORY | 0    | Child.name
        BACKEND | 0    | Child.name
    }

    @Unroll
    def 'first root failure wins when caught before later #laterKind failure'() {
        given:
        def rootCause = new IllegalStateException('first backend failure')
        def laterCause = laterKind == 'linkage' ? new NoClassDefFoundError('later') : new IllegalArgumentException('later')
        def catalog = new TargetCatalog([new TargetCatalog.Registration(Child,
            { body -> Child.Create.With(body) }, { Child child -> throw rootCause })])
        script('precedence', '''
            try { render(Child) { value 'valid' } } catch (Exception ignored) {}
            throw subsequentFailure
        ''')
        when:
        run(plan(catalog).prepare(), [subsequentFailure: laterCause])
        then:
        def failure = thrown(RenderExecutionException)
        failure.phase() == BACKEND
        failure.rootPosition() == 0
        failure.targetType() == Child.name
        failure.cause.is(rootCause)
        failure.suppressed.length == 0
        where:
        laterKind << ['exception', 'linkage']
    }

    @Unroll
    def 'one KafkaUser render builds a projection sized ACL list using loops and conditionals inside the root: #label'() {
        given:
        script('user', '''
            Map projected = model
            render(KafkaUser) {
                assert resolveStrategy == Closure.DELEGATE_ONLY
                name projected.name
                for (Map entry in projected.acls) {
                    if (entry.enabled) {
                        acl {
                            assert resolveStrategy == Closure.DELEGATE_ONLY
                            resource entry.resource
                            if (entry.writable) {
                                for (String op in ['Read', 'Write']) { operation op }
                            } else {
                                operation 'Read'
                            }
                        }
                    }
                }
            }
        ''')
        def catalog = new TargetCatalog([new TargetCatalog.Registration(KafkaUser,
            { body -> KafkaUser.Create.With(body) }, { KafkaUser user ->
                [text(user.name + ':' + user.acls.collect { it.resource + '=' + it.operations.join(',') }.join(';'))]
            })])
        def projection = [name: 'consumer', acls: entries]
        when:
        def ledger = run(plan(catalog).prepare(), [model: projection])
        then:
        ledger.contributions().size() == 1
        ledger.contributions()[0].origin().rootPosition() == 0
        ledger.contributions()[0].output().content() == expected
        where:
        label     | entries                                                                                                                  | expected
        'empty'   | []                                                                                                                       | 'consumer:'
        'one'     | [[enabled: true, resource: 'orders', writable: false]]                                                                     | 'consumer:orders=Read'
        'several' | [[enabled: true, resource: 'orders', writable: true], [enabled: false, resource: 'hidden'], [enabled: true, resource: 'events', writable: false]] | 'consumer:orders=Read,Write;events=Read'
    }

    @Unroll
    def 'later #failureKind failure returns no partial ledger and retains most specific origin and cause'() {
        given:
        script('a', "render(Target) { value 'first' }")
        script('b', "render(Target) { value 'second' }\n" + failingCode)
        def backendFailure = new IllegalStateException('backend exploded')
        def catalog = targets { Target target ->
            if (target.value == 'explode') throw backendFailure
            [text(target.value)]
        }
        def prepared = plan(catalog).prepare()
        ContributionLedger released = null
        when:
        released = run(prepared)
        then:
        def failure = thrown(RenderExecutionException)
        released == null
        failure.phase() == phase
        failure.entryPosition() == 1
        failure.rootPosition() == root
        failure.source().relativePath() == 'b.render.groovy'
        failure.rendererId() == 'groovy-script'
        failure.message.contains('checkout')
        failure.message.contains(failingCode.contains('Child') ? 'Child' : 'b.render.groovy')
        failure.cause != null
        phase != BACKEND || failure.cause.is(backendFailure)
        Trace.events.take(4) == ['create', 'apply:first', 'create', 'apply:second']
        where:
        failureKind | failingCode                                 | phase   | root
        'root'      | 'render(Child) { value missingProjection }'  | FACTORY | 1
        'validation'| 'render(Child) {}'                          | FACTORY | 1
        'backend'   | "render(Target) { value 'explode' }"        | BACKEND | 1
        'conditional factory' | 'renderIf(true, Child) {}'                 | FACTORY | 1
        'conditional backend' | "renderIf(true, Target) { value 'explode' }" | BACKEND | 1
        'entry'     | "throw new IllegalArgumentException('end')" | SCRIPT  | null
    }

    def 'a caught root failure still invalidates the run'() {
        given:
        script('a', "try { render(Child) {} } catch (Exception ignored) {}; render(Child) { value 'later' }")
        when:
        run(plan().prepare())
        then:
        def failure = thrown(RenderExecutionException)
        failure.phase() == FACTORY
        failure.rootPosition() == 0
    }

    @Unroll
    def 'unregistered and keyed unsupported roots fail clearly: #type'() {
        given:
        script('a', "render($type) { value 'no' }")
        when:
        run(plan(new TargetCatalog([])).prepare())
        then:
        def failure = thrown(RenderExecutionException)
        failure.phase() == FACTORY
        failure.rootPosition() == 0
        failure.cause.message.contains('No factory/backend registration')
        failure.message.contains(type)
        failure.cause.message.contains('no inferred keys')
        Trace.events.empty
        where:
        type << ['Target', 'Keyed']
    }

    def 'implicit binding source reads fail inside generated builder but retain root frame'() {
        given:
        script('a', 'render(Target) { value model.name }')
        when:
        run(plan().prepare(), [model: SourceInput.Create.With(name: 'input')])
        then:
        def failure = thrown(RenderExecutionException)
        failure.phase() == FACTORY
        failure.rootPosition() == 0
        chain(failure).any { it instanceof MissingPropertyException }
    }

    @Unroll
    def 'compilation fails during preparation before any entry execution for #part'() {
        given:
        script('a', "render(Target) { value 'never executed' }")
        script('b', part == 'entry' ? 'if (' : 'render(Child) { value local.Names.name() }')
        write('helpers/Names.groovy', part == 'dependency' ? 'class Names { invalid (' : 'class Names {}')
        when:
        plan(targets(), part == 'dependency' ? ['helpers/Names.groovy'] : []).prepare()
        then:
        def failure = thrown(RenderPlanException)
        failure.phase() == RenderPlanException.Phase.PREPARATION
        chain(failure).any { it instanceof org.codehaus.groovy.control.MultipleCompilationErrorsException }
        Trace.events.empty
        where:
        part << ['entry', 'dependency']
    }

    def 'backend may contribute zero outputs after successful lifecycle'() {
        given:
        script('a', "render(Target) { value 'completed' }")
        when:
        def ledger = run(plan(targets { [] }).prepare())
        then:
        ledger.contributions().empty
        Trace.events == ['create', 'apply:completed']
    }

    def 'invalid factory result retains factory context and original type failure'() {
        given:
        script('a', 'render(Target) {}')
        def catalog = new TargetCatalog([new TargetCatalog.Registration(Target, { 'wrong type' }, { [] })])
        when:
        run(plan(catalog).prepare())
        then:
        def failure = thrown(RenderExecutionException)
        failure.phase() == FACTORY
        failure.targetType() == Target.name
        failure.cause instanceof ClassCastException
    }

    def 'backend must return finished valid content and cannot expose mutable output lists'() {
        given:
        def outputs = [text('saved')]
        script('a', "render(Target) { value 'input' }")
        def prepared = plan(targets { outputs }).prepare()
        when:
        def ledger = run(prepared)
        outputs.clear()
        then:
        ledger.contributions()*.output()*.content() == ['saved']
    }

    def 'assertion failures retain script phase and source'() {
        given:
        script('a', 'assert false: "authored assertion"')
        when:
        run(plan().prepare())
        then:
        def failure = thrown(RenderExecutionException)
        failure.phase() == SCRIPT
        failure.source().relativePath() == 'a.render.groovy'
        failure.cause instanceof AssertionError
    }

    @Unroll
    def 'missing explicit #missing is rejected at registration'() {
        when:
        new TargetCatalog.Registration(Child, factory, backend)
        then:
        def failure = thrown(NullPointerException)
        failure.message == missing
        where:
        missing   | factory                                   | backend
        'factory' | null                                      | { [] }
        'backend' | { body -> Child.Create.With(body) }        | null
    }

    def 'duplicate target registrations are rejected'() {
        given:
        def registration = new TargetCatalog.Registration(Child, { Child.Create.With(it) }, { [] })
        when:
        new TargetCatalog([registration, registration])
        then:
        thrown(IllegalArgumentException)
    }

    static List<Throwable> chain(Throwable failure) {
        def result = []
        for (def cause = failure; cause != null; cause = cause.cause) result << cause
        result
    }
}
