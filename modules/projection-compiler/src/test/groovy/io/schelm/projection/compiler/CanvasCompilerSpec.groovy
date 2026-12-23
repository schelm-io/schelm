// SPDX-License-Identifier: Apache-2.0
package io.schelm.projection.compiler

import groovy.lang.GroovyClassLoader
import io.schelm.projection.CanvasConstructor
import io.schelm.projection.Donor
import org.codehaus.groovy.control.MultipleCompilationErrorsException
import org.codehaus.groovy.control.messages.SyntaxErrorMessage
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

    private static boolean hasDiagnostic(MultipleCompilationErrorsException failure, String message, int line) {
        failure.errorCollector.errors.findAll { it instanceof SyntaxErrorMessage }.any {
            it.cause.originalMessage.contains(message) && it.cause.startLine == line
        }
    }
}
