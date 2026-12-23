// SPDX-License-Identifier: Apache-2.0
package io.schelm.projection.compiler

import groovy.lang.GroovyClassLoader
import io.schelm.projection.CanvasConstructor
import io.schelm.projection.Donor
import org.codehaus.groovy.control.MultipleCompilationErrorsException
import org.codehaus.groovy.control.messages.SyntaxErrorMessage
import spock.lang.Issue
import spock.lang.See
import spock.lang.Specification
import spock.lang.Tag

import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Modifier
import java.lang.reflect.ParameterizedType

class CanvasCompilerSpec extends Specification {

    private final GroovyClassLoader loader = new GroovyClassLoader(getClass().classLoader)

    def cleanup() {
        loader.close()
    }

    def 'a generated constructor binds ordered donors and supports statically compiled callers'() {
        when:
        def caller = loader.parseClass('''\
            import groovy.transform.CompileStatic
            import io.schelm.projection.*

            @CompileStatic
            class Caller {
                static Summary create(Region region, Service service) {
                    new Summary(region, service)
                }
            }

            class Region { String code }
            class Service { String name }

            @Canvas(from = { service })
            class Summary {
                @Donor Region region
                @Donor Service service
                String name
                @From({ service.name + '@' + region.code }) String label
                @From({ service }) @Project Details details
            }

            @Canvas
            class Details {
                @Donor Service service
                @From({ service.name.toUpperCase(Locale.ROOT) }) String value
            }
            '''.stripIndent(), 'Caller.groovy')
        def regionType = loader.loadClass('Region')
        def serviceType = loader.loadClass('Service')
        def region = regionType.newInstance(code: 'west')
        def service = serviceType.newInstance(name: 'events')
        def summary = caller.create(region, service)
        def constructor = summary.class.getConstructor(regionType, serviceType)

        then:
        summary.class.declaredConstructors.toList() == [constructor]
        constructor.isAnnotationPresent(CanvasConstructor)
        summary.class.getDeclaredField('service').isAnnotationPresent(Donor)
        constructor.parameters.every { it.declaredAnnotations.length == 0 }
        summary.region.is(region)
        summary.service.is(service)
        summary.name == 'events'
        summary.label == 'events@west'
        summary.details.service.is(service)
        summary.details.value == 'EVENTS'
    }

    @Tag('documentary')
    @See('https://github.com/schelm-io/schelm/blob/main/integration/projection/README.md#required-donors')
    def 'a later null donor is rejected before projection work even when unused'() {
        given:
        def caller = loader.parseClass('''\
            package example

            import groovy.transform.CompileStatic
            import io.schelm.projection.*

            @CompileStatic
            class Caller {
                static DeliveryView create(DeliveryInput input, String region) {
                    new DeliveryView(input, region)
                }
            }

            @Canvas
            class DeliveryView {
                @Donor DeliveryInput input
                @Donor String region
                @From({ input.record('selector') }) String label
                @From({ input }) @Project EndpointView endpoint
                @Role(Role.Type.CONTRIBUTED) String note
                String localNote

                @Contribute
                private void contribute() {
                    note = input.record('contribution')
                }
            }

            @Canvas
            class EndpointView {
                @Donor DeliveryInput input
                @From({ input.record('nested') }) String host
            }

            class DeliveryInput {
                final List<String> steps = []

                String record(String step) {
                    steps.add(step)
                    null
                }
            }
            '''.stripIndent(), 'Caller.groovy')
        def input = loader.loadClass('example.DeliveryInput').getDeclaredConstructor().newInstance()
        def region = new String('west')

        when:
        def view = caller.create(input, region)

        then:
        view.input.is(input)
        view.region.is(region)
        view.endpoint.input.is(input)
        Modifier.isFinal(view.class.getDeclaredField('region').modifiers)
        view.label == null
        view.endpoint.host == null
        view.note == null
        view.localNote == null
        input.steps == ['selector', 'nested', 'contribution']

        when:
        input.steps.clear()
        caller.create(input, null)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == "Canvas example.DeliveryView requires non-null donor 'region'"
        input.steps.empty
    }

    def 'generic Project retains field operations and does not lower ordinary Groovy locals'() {
        given:
        assert loader.getResource('io/schelm/renderscript/RenderScript.class') == null

        expect:
        loader.parseClass('''
            import io.schelm.projection.*

            @Canvas
            class OperationView {
                @Donor String source
                @From({ source }) @Project({ it.toUpperCase() }) String upper
            }
            @Canvas
            class Child {
                @Donor String word
                @Donor Integer suffix
                @From({ word + suffix }) String label
            }
            @Canvas
            class Children {
                @Donor List<String> words
                @Donor Integer suffix
                @From({ words }) @Project(with = { [suffix] }) List<Child> items
            }
            assert new OperationView('hello').upper == 'HELLO'
            assert new Children(['a', 'b'], 3).items*.label == ['a3', 'b3']
            @Project OperationView local
            assert local == null
            local = new OperationView('world')
            assert local.upper == 'WORLD'
            true
            ''', 'ProjectFields.groovy').getDeclaredConstructor().newInstance().run()
    }

    def 'generic Project retains its #form field check'() {
        when:
        loader.parseClass('import io.schelm.projection.*\n' + body, 'InvalidField.groovy')

        then:
        def error = thrown(MultipleCompilationErrorsException)
        error.message.contains(diagnostic)

        where:
        form           | body                                                                                | diagnostic
        'Canvas owner' | 'class View { @Project String field }'                                               | 'ClassNeedsAnnotationCheck'
        'non-static'   | '@Canvas class View { @Donor String input; @From({ input }) @Project static String field }' | 'ModifiersCheck'
        'donor'        | '@Canvas class View { @Donor @Project String field }'                                | 'NotTogetherWithCheck'
    }

    def 'separately compiled donor markers compose through a diamond and copy only opted-in metadata'() {
        given:
        loader.parseClass('''\
            import io.schelm.projection.*
            import java.lang.annotation.*

            @Donor
            @Target(ElementType.ANNOTATION_TYPE)
            @Retention(RetentionPolicy.RUNTIME)
            @interface RootInput {}

            @RootInput
            @Retention(RetentionPolicy.RUNTIME)
            @interface LeftInput {}

            @RootInput
            @Retention(RetentionPolicy.RUNTIME)
            @interface RightInput {}

            @LeftInput @RightInput
            @CopyToDonorParameter
            @Target([ElementType.FIELD, ElementType.PARAMETER])
            @Retention(RetentionPolicy.RUNTIME)
            @interface Input {
                Class contract()
                String[] tags()
            }

            @Target(ElementType.FIELD)
            @Retention(RetentionPolicy.RUNTIME)
            @interface Label {}

            class Service { String name }
            '''.stripIndent(), 'RootInput.groovy')
        def serviceType = loader.loadClass('Service')
        def inputMarker = loader.loadClass('Input')
        def fieldLabel = loader.loadClass('Label')

        when:
        def viewType = loader.parseClass('''\
            import io.schelm.projection.*

            @Canvas(from = { service })
            class ServiceView {
                @Input(contract = Service, tags = ['primary', 'audit']) @Label Service service
                @Input(contract = Service, tags = ['members']) List<Service> members
                String name
                @From({ members }) @Project List<MemberView> views
            }

            @Canvas
            class MemberView {
                @Input(contract = Service, tags = ['child']) Service member
            }
            '''.stripIndent(), 'ServiceView.groovy')
        def constructor = viewType.getConstructor(serviceType, List)
        def service = serviceType.newInstance(name: 'events')
        def members = [service]
        def view = constructor.newInstance(service, members)

        then:
        viewType.declaredConstructors.toList() == [constructor]
        constructor.isAnnotationPresent(CanvasConstructor)
        (constructor.genericParameterTypes[1] as ParameterizedType).actualTypeArguments.toList() == [serviceType]
        constructor.parameters[0].declaredAnnotations*.annotationType() == [inputMarker]
        def copied = constructor.parameters[0].getAnnotation(inputMarker)
        copied.contract().is(serviceType)
        copied.tags().toList() == ['primary', 'audit']
        constructor.parameters[1].getAnnotation(inputMarker).tags().toList() == ['members']
        viewType.getDeclaredField('service').isAnnotationPresent(fieldLabel)
        view.service.is(service)
        view.members.is(members)
        view.name == 'events'
        view.views.size() == 1
        view.views.first().member.is(service)

        when:
        constructor.newInstance(service, null)

        then:
        def failure = thrown(InvocationTargetException)
        failure.cause instanceof IllegalArgumentException
        failure.cause.message == "Canvas ServiceView requires non-null donor 'members'"
    }

    def 'direct Donor misuse reports #diagnostic at the authored field'() {
        when:
        loader.parseClass("""\
            import io.schelm.projection.*

            ${canvas}
            class Invalid {
                ${declaration}
            }
            """.stripIndent(), 'Invalid.groovy')

        then:
        def failure = thrown(MultipleCompilationErrorsException)
        hasDiagnostic(failure, diagnostic, 5)
        failure.message.contains('Invalid.groovy')

        where:
        canvas    | declaration                        | diagnostic
        ''        | '@Donor String orphan'             | '@Donor fields require a @Canvas class'
        '@Canvas' | '@Donor(unknown = true) String x'   | "'unknown' is not part of the annotation"
        '@Canvas' | '@Donor @Donor String x'            | 'Cannot specify duplicate annotation'
    }

    def 'a donor composition cycle reports the chain on the annotation that uses it'() {
        when:
        loader.parseClass('''\
            import io.schelm.projection.*

            @Donor @NestedInput
            @interface RootInput {}

            @RootInput
            @interface NestedInput {}

            @Canvas
            class Invalid {
                @NestedInput String input
            }
            '''.stripIndent(), 'Invalid.groovy')

        then:
        def failure = thrown(MultipleCompilationErrorsException)
        hasDiagnostic(failure, 'Cyclic Canvas donor composition: NestedInput -> RootInput -> NestedInput', 11)
    }

    def 'a composed donor cannot also be a derived field'() {
        when:
        loader.parseClass('''\
            import io.schelm.projection.*

            @Donor
            @interface Input {}

            @Canvas
            class Invalid {
                @Donor String source
                @Input @From({ source }) String derived
            }
            '''.stripIndent(), 'Invalid.groovy')

        then:
        def failure = thrown(MultipleCompilationErrorsException)
        hasDiagnostic(failure, 'A Canvas donor cannot be combined with @From', 9)
    }

    def 'projection compilation rejects #description on the authored source line'() {
        when:
        loader.parseClass("""\
            import groovy.transform.TypeChecked
            import io.schelm.projection.*

            class Input { String label }
            @Canvas
            class View {
                @Donor Input input
                ${selector}
            }
            @TypeChecked
            class Caller {
                static View create(Input input) {
                    ${construction}
                }
            }
            """.stripIndent(), 'Caller.groovy')

        then:
        def failure = thrown(MultipleCompilationErrorsException)
        hasDiagnostic(failure, diagnostic, line)

        where:
        description                 | selector                               | construction      || line | diagnostic
        'assignment coercion'       | '@From({ input }) String name'         | 'new View(input)'  || 8    | 'Projection selector type Input is not assignable to java.lang.String'
        'unknown selector property' | '@From({ input.missing }) String name' | 'new View(input)'  || 8    | 'No such property: missing for class: Input'
        'wrong constructor type'    | '@From({ input.label }) String name'   | "new View('text')" || 13   | 'Cannot find matching constructor View(java.lang.String)'
    }

    @Tag('documentary')
    @See('https://github.com/schelm-io/schelm/blob/main/integration/projection/README.md#constructor-annotations')
    @Issue('https://github.com/schelm-io/schelm/issues/101')
    def 'a Canvas adds runtime constructor metadata supplied by a convention'() {
        when:
        loader.parseClass('''\
            import groovy.transform.CompileStatic
            import io.schelm.projection.*
            import java.lang.annotation.*

            @Retention(RetentionPolicy.RUNTIME)
            @Target(ElementType.CONSTRUCTOR)
            @interface Audited {
                String category() default 'ledger'
            }

            @ConstructorAnnotations([Audited])
            @Retention(RetentionPolicy.RUNTIME)
            @Target(ElementType.ANNOTATION_TYPE)
            @interface LedgerConstructor {}

            @LedgerConstructor
            @Retention(RetentionPolicy.RUNTIME)
            @Target(ElementType.TYPE)
            @interface LedgerView {}

            @CompileStatic
            class Example {
                static void verify() {
                    String input = new String('west')
                    Summary summary = new Summary(input)
                    assert summary.region.is(input)
                    assert summary.label == 'ledger@west'
                    def constructor = Summary.getConstructor(String)
                    assert constructor.isAnnotationPresent(CanvasConstructor)
                    assert constructor.getAnnotation(Audited).category() == 'ledger'
                }
            }

            @Canvas
            @LedgerView
            class Summary {
                @Donor String region
                @From({ 'ledger@' + region }) String label
            }
            '''.stripIndent(), 'Example.groovy')

        loader.loadClass('Example').verify()

        then:
        noExceptionThrown()
    }

    def 'direct and composed requests emit each constructor annotation once in discovery order'() {
        given:
        loader.parseClass('''\
            import io.schelm.projection.*
            import java.lang.annotation.*

            @Retention(RetentionPolicy.RUNTIME)
            @Target(ElementType.CONSTRUCTOR)
            @interface DirectMark {}

            @Retention(RetentionPolicy.RUNTIME)
            @interface LeftMark {}

            @Retention(RetentionPolicy.RUNTIME)
            @Target(ElementType.CONSTRUCTOR)
            @interface RightMark {}

            @Retention(RetentionPolicy.RUNTIME)
            @Target(ElementType.CONSTRUCTOR)
            @interface RootMark {}

            @Retention(RetentionPolicy.RUNTIME)
            @ConstructorAnnotations([RootMark, CanvasConstructor])
            @interface Root {}

            @Retention(RetentionPolicy.RUNTIME)
            @ConstructorAnnotations(LeftMark)
            @Root
            @interface Left {}

            @Retention(RetentionPolicy.RUNTIME)
            @ConstructorAnnotations([RightMark])
            @Root
            @interface Right {}

            @Retention(RetentionPolicy.RUNTIME)
            @Right @Left
            @interface Diamond {}
            '''.stripIndent(), 'Diamond.groovy')

        when:
        def view = loader.parseClass('''\
            import io.schelm.projection.*

            @Diamond
            @Canvas
            @ConstructorAnnotations([DirectMark, RightMark, DirectMark, CanvasConstructor])
            class AnnotatedView {
                @Donor String source
            }
            '''.stripIndent(), 'AnnotatedView.groovy')

        then:
        view.getConstructor(String).declaredAnnotations*.annotationType()*.simpleName ==
                ['CanvasConstructor', 'DirectMark', 'RightMark', 'LeftMark', 'RootMark']
    }

    def 'direct and composed metadata do not activate the transform'() {
        when:
        loader.parseClass('''\
            import io.schelm.projection.*

            @ConstructorAnnotations([CanvasConstructor])
            @interface Convention {}

            @Convention
            @ConstructorAnnotations([CanvasConstructor])
            class InactiveView {}
            '''.stripIndent(), 'InactiveView.groovy')

        then:
        !loader.loadClass('InactiveView').getConstructor().isAnnotationPresent(CanvasConstructor)
    }

    def 'a constructor annotation request rejects #request at its authored site'() {
        when:
        loader.parseClass("""\
            import io.schelm.projection.*
            import java.lang.annotation.*

            @Target(ElementType.FIELD) @interface FieldOnly {}
            @Target(ElementType.TYPE_USE) @interface TypeUseOnly {}
            @Target(ElementType.CONSTRUCTOR) @interface Required { String name() }
            @Target(ElementType.CONSTRUCTOR) @interface SpecialName { String dataVariableNames() }

            @Canvas
            @ConstructorAnnotations([$request])
            class Invalid { @Donor String source }
            """.stripIndent(), 'Invalid.groovy')

        then:
        def failure = thrown(MultipleCompilationErrorsException)
        hasDiagnostic(failure, diagnostic, 10)

        where:
        request       | diagnostic
        'String'      | 'java.lang.String is not an annotation'
        'FieldOnly'   | 'Annotation @FieldOnly is not allowed on element CONSTRUCTOR'
        'TypeUseOnly' | 'Annotation @TypeUseOnly is not allowed on element CONSTRUCTOR'
        'Required'    | "Constructor annotation @Required requires a default for member 'name'"
        'SpecialName' | "Constructor annotation @SpecialName requires a default for member 'dataVariableNames'"
        '{ 1 }'       | 'ConstructorAnnotations requires annotation class literals'
    }

    def 'an invalid binary convention with #problem reports the authored convention use'() {
        given:
        loader.parseClass('''\
            import io.schelm.projection.*
            import java.lang.annotation.*

            @Target(ElementType.FIELD) @interface FieldOnly {}

            @Retention(RetentionPolicy.RUNTIME)
            @ConstructorAnnotations(FieldOnly)
            @interface FieldConvention {}

            @Target(ElementType.CONSTRUCTOR) @interface Required { String name() }

            @Retention(RetentionPolicy.RUNTIME)
            @ConstructorAnnotations(Required)
            @interface RequiredConvention {}
            '''.stripIndent(), 'FieldConvention.groovy')

        when:
        loader.parseClass("""\
            import io.schelm.projection.*

            @Canvas
            @$convention
            class Invalid { @Donor String source }
            """.stripIndent(), 'Invalid.groovy')

        then:
        def failure = thrown(MultipleCompilationErrorsException)
        hasDiagnostic(failure, diagnostic, 4)

        where:
        problem           | convention           | diagnostic
        'a field target'  | 'FieldConvention'    | 'Annotation @FieldOnly is not allowed on element CONSTRUCTOR'
        'a required name' | 'RequiredConvention' | "Constructor annotation @Required requires a default for member 'name'"
    }

    def 'a relevant constructor convention cycle reports the chain on the annotation that uses it'() {
        when:
        loader.parseClass('''\
            import io.schelm.projection.*

            @Nested @ConstructorAnnotations(CanvasConstructor)
            @interface Root {}

            @Root
            @interface Nested {}

            @Canvas
            @Nested
            class Invalid { @Donor String source }
            '''.stripIndent(), 'Invalid.groovy')

        then:
        def failure = thrown(MultipleCompilationErrorsException)
        hasDiagnostic(failure, 'Cyclic Canvas constructor annotation composition: Nested -> Root -> Nested', 10)
    }

    def 'annotation cycles unrelated to constructor metadata do not fail Canvas compilation'() {
        when:
        loader.parseClass('''\
            import io.schelm.projection.*

            @Nested @interface Root {}
            @Root @interface Nested {}

            @Canvas
            @Nested
            @ConstructorAnnotations(CanvasConstructor)
            class Valid { @Donor String source }
            '''.stripIndent(), 'Valid.groovy')

        then:
        loader.loadClass('Valid').getConstructor(String).declaredAnnotations*.annotationType() == [CanvasConstructor]
    }

    private static boolean hasDiagnostic(MultipleCompilationErrorsException failure, String message, int line) {
        failure.errorCollector.errors.findAll { it instanceof SyntaxErrorMessage }.any {
            it.cause.originalMessage.contains(message) && it.cause.startLine == line
        }
    }
}
