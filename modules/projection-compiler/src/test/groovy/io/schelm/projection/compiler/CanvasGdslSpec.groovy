// SPDX-License-Identifier: Apache-2.0
package io.schelm.projection.compiler

import groovy.lang.GroovyClassLoader
import org.codehaus.groovy.control.CompilerConfiguration
import spock.lang.Issue
import spock.lang.See
import spock.lang.Specification
import spock.lang.Tag
import spock.lang.TempDir

import java.nio.file.Files
import java.nio.file.Path

@Issue('https://github.com/schelm-io/schelm/issues/104')
class CanvasGdslSpec extends Specification {

    @TempDir
    Path output

    private static final String WORKLOAD_SOURCE = '''\
        package example

        import groovy.transform.CompileStatic
        import io.schelm.projection.*
        import java.lang.annotation.*

        class ApplicationInput { String name }
        class EnvironmentInput { String name }

        @Donor
        @Retention(RetentionPolicy.RUNTIME)
        @Target(ElementType.FIELD)
        @interface EnvironmentDonor {}

        @Canvas
        class WorkloadView {
            @Donor ApplicationInput model
            @EnvironmentDonor EnvironmentInput environment
            @From({ model.name }) String name
        }

        @CompileStatic
        class Caller {
            static String renderName() {
                def model = new ApplicationInput(name: 'orders')
                def environment = new EnvironmentInput(name: 'prod')
                new WorkloadView(model, environment).name
            }
        }
        '''.stripIndent()

    @Tag('documentary')
    @See('https://github.com/schelm-io/schelm/blob/main/integration/projection/README.md#intellij-canvas-constructor-parameters')
    def 'a source-authored WorkloadView has matching constructor metadata and remains callable'() {
        given:
        def loader = compile(WORKLOAD_SOURCE, true)
        def descriptor = output.resolve('schelm-canvas.gdsl')

        expect:
        !Files.exists(descriptor)

        when:
        GenerateCanvasGdsl.generate(descriptor, loader, 'example.WorkloadView')
        def text = Files.readString(descriptor)

        then:
        text.readLines().findAll { it.startsWith('contribute(') } == [
                "contribute(ctype: PsiJavaPatterns.psiClass().withQualifiedName('example.WorkloadView')) {"
        ]
        text.contains("constructor name: 'WorkloadView', containingClass: 'example.WorkloadView', " +
                "params: ['model': 'example.ApplicationInput', 'environment': 'example.EnvironmentInput']")
        loader.loadClass('example.Caller').renderName() == 'orders'

        cleanup:
        loader?.close()
    }

    def 'regeneration replaces the old signature without initializing Canvas or donor classes'() {
        given:
        def original = compile(WORKLOAD_SOURCE, true)
        def revisedSource = WORKLOAD_SOURCE
                .replace('class EnvironmentInput { String name }', '''
                    class EnvironmentInput {
                        static { throw new AssertionError('Donor was initialized') }
                    }
                    '''.stripIndent())
                .replace('@EnvironmentDonor EnvironmentInput environment',
                        '@EnvironmentDonor List<EnvironmentInput> regions')
                .replace('class WorkloadView {', '''
                    class WorkloadView {
                        static { throw new AssertionError('Canvas was initialized') }
                    '''.stripIndent())
                .split('@CompileStatic')[0]
        def revised = compile(revisedSource, true)
        def descriptor = output.resolve('schelm-canvas.gdsl')

        when:
        GenerateCanvasGdsl.generate(descriptor, original, 'example.WorkloadView')
        GenerateCanvasGdsl.generate(descriptor, revised, 'example.WorkloadView')
        def text = Files.readString(descriptor)

        then:
        text.contains("params: ['model': 'example.ApplicationInput', 'regions': 'java.util.List<example.EnvironmentInput>']")
        !text.contains("'environment'")

        when:
        GenerateCanvasGdsl.generate(descriptor, revised, 'example.WorkloadView')

        then:
        Files.readString(descriptor) == text

        cleanup:
        original?.close()
        revised?.close()
    }

    def 'generation requires actual names in the finished constructor'() {
        given:
        def loader = compile(WORKLOAD_SOURCE, false)
        def descriptor = output.resolve('schelm-canvas.gdsl')

        when:
        GenerateCanvasGdsl.generate(descriptor, loader, 'example.WorkloadView')

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message.contains("Compile example.WorkloadView with Groovy's parameters option enabled")
        !Files.exists(descriptor)

        cleanup:
        loader?.close()
    }

    def 'a static nested Canvas with #donorType uses exact qualified names'() {
        given:
        def loader = compile("""
            package example

            import io.schelm.projection.*

            class Outer {
                @Canvas
                static class Nested<T> {
                    @Donor ${donorType} names
                }
            }
            """, true)
        def descriptor = output.resolve('schelm-canvas.gdsl')

        when:
        GenerateCanvasGdsl.generate(descriptor, loader, 'example.Outer$Nested')

        then:
        def text = Files.readString(descriptor)
        text.contains("contribute(ctype: PsiJavaPatterns.psiClass().withQualifiedName('example.Outer.Nested'))")
        text.contains("constructor name: 'Nested', containingClass: 'example.Outer.Nested', " +
                "params: ['names': '${qualifiedType}']")

        cleanup:
        loader?.close()

        where:
        donorType              | qualifiedType
        'List<String>'         | 'java.util.List<java.lang.String>'
        'List<String>[]'       | 'java.util.List<java.lang.String>[]'
        'List<? super String>' | 'java.util.List<? super java.lang.String>'
    }

    def 'a non-static inner Canvas is callable but cannot generate GDSL'() {
        given:
        def loader = compile('''
            package example

            import io.schelm.projection.*

            class Outer {
                @Canvas
                class Inner { @Donor String model }

                String render() { new Inner('orders').model }
            }
            ''', true)
        def descriptor = output.resolve('schelm-canvas.gdsl')
        assert loader.loadClass('example.Outer').getConstructor().newInstance().render() == 'orders'

        when:
        GenerateCanvasGdsl.generate(descriptor, loader, 'example.Outer$Inner')

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Cannot generate Canvas GDSL for example.Outer$Inner: ' +
                'select a top-level or static nested Canvas class'
        !Files.exists(descriptor)

        cleanup:
        loader?.close()
    }

    def 'a donor with type #donorType is callable but cannot generate GDSL'() {
        given:
        def loader = compile("""
            package example

            import io.schelm.projection.*

            @Canvas
            class GenericView<T> { @Donor ${donorType} model }

            class Caller {
                static Object render() { new GenericView<String>(${value}).model }
            }
            """, true)
        def descriptor = output.resolve('schelm-canvas.gdsl')
        assert loader.loadClass('example.Caller').render() == expected

        when:
        GenerateCanvasGdsl.generate(descriptor, loader, 'example.GenericView')

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message.contains("example.GenericView donor 'model': type variable 'T'")
        !Files.exists(descriptor)

        cleanup:
        loader?.close()

        where:
        donorType           | value        | expected
        'T'                 | "'orders'"   | 'orders'
        'List<T>'           | "['orders']" | ['orders']
        'List<? extends T>' | "['orders']" | ['orders']
    }

    def 'generation rejects a marker contract with #shape'() {
        given:
        def loader = compile("""
            package example
            import io.schelm.projection.CanvasConstructor

            class Candidate { ${constructors} }
            """, true)
        def descriptor = output.resolve('schelm-canvas.gdsl')

        when:
        GenerateCanvasGdsl.generate(descriptor, loader, 'example.Candidate')

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == message
        !Files.exists(descriptor)

        cleanup:
        loader?.close()

        where:
        shape                   | constructors                                                                                     | message
        'no marker'             | 'Candidate(String donor) {}'                                                                    | 'Expected exactly one @CanvasConstructor on example.Candidate, found 0'
        'two markers'           | '@CanvasConstructor Candidate(String donor) {}\n @CanvasConstructor private Candidate(int n) {}' | 'Expected exactly one @CanvasConstructor on example.Candidate, found 2'
        'a private constructor' | '@CanvasConstructor private Candidate(String donor) {}'                                         | 'Expected a public @CanvasConstructor with donor parameters on example.Candidate'
        'zero donors'           | '@CanvasConstructor Candidate() {}'                                                             | 'Expected a public @CanvasConstructor with donor parameters on example.Candidate'
    }

    private GroovyClassLoader compile(String source, boolean parameters) {
        def config = new CompilerConfiguration()
        config.parameters = parameters
        def loader = new GroovyClassLoader(getClass().classLoader, config)
        loader.parseClass(source, 'WorkloadView.groovy')
        loader
    }
}
