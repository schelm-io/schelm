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

    private GroovyClassLoader compile(String source, boolean parameters) {
        def config = new CompilerConfiguration()
        config.parameters = parameters
        def loader = new GroovyClassLoader(getClass().classLoader, config)
        loader.parseClass(source, 'WorkloadView.groovy')
        loader
    }
}
