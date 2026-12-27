// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli

import io.schelm.runtime.DeclaredInputs
import io.schelm.runtime.DeclaredInputFailure
import io.schelm.distribution.PreparedProduct
import io.schelm.distribution.ProductDescriptor
import spock.lang.Specification
import spock.lang.TempDir
import java.nio.file.*

/** Real compiled defining JAR and immutable input identities, without rendering/network work. */
class DeclaredInputContractSpec extends Specification {
    @TempDir Path directory

    def 'dependencies distinguish selected bytes source and omitted optional input before Application construction'() {
        expect:
        withPlan { plan, source ->
            def constructed = plan.construct(directory.resolve('schelm.yaml'), [topicCatalog:'topics.json'])
            def dependencies = constructed.dependencies()
            assert dependencies*.name() == ['topicCatalog','extraCatalog']
            assert dependencies[0].source() == source.toPath()
            assert dependencies[0].format() == 'json'
            assert dependencies[0].packageSource() == 'file:///neutral/application.zip#sha256='+'a'*64
            assert dependencies[0].definingJar() == 'lib/inputs.jar'
            assert dependencies[1].source() == null && dependencies[1].format() == null
            assert constructed.context().topicCatalog.entries.events.partitions == 3
            assert constructed.context().containsKey('extraCatalog') && constructed.context().extraCatalog == null
            true
        }
    }

    def 'shared relative sources use the descriptor directory independently of process cwd'() {
        expect:
        withPlan { plan, source ->
            def result = plan.construct(directory.resolve('deployments/north/schelm.yaml'), [topicCatalog:'../../topics.json'])
            assert result.dependencies()[0].source() == source.toPath()
            true
        }
    }

    def 'selection never interprets #path as a local relative data source'() {
        when:
        withPlan { plan, source -> plan.construct(directory.resolve('schelm.yaml'), [topicCatalog:path]) }
        then:
        def failure = thrown(DeclaredInputFailure)
        failure.kind() == DeclaredInputFailure.Kind.SOURCE_SELECTION
        where:
        path << ['', ' ', '/absolute/topics.json', 'https://example.invalid/topics.json', 'file:///topics.json', 'C:\\topics.json']
    }

    def 'all selection and source checks precede typed construction: #reason'() {
        when:
        withPlan { plan, source ->
            source.text='{"entries":{"events":{"partitions":0}}}'
            plan.construct(directory.resolve('schelm.yaml'), selections)
        }
        then:
        def failure = thrown(DeclaredInputFailure)
        failure.kind() == kind
        failure.name() == name
        where:
        reason | selections | kind | name
        'unknown before missing file' | [unknown:'missing.json'] | DeclaredInputFailure.Kind.UNKNOWN_SELECTION | 'unknown'
        'unknown before invalid path' | [unknown:'https://example.invalid/data'] | DeclaredInputFailure.Kind.UNKNOWN_SELECTION | 'unknown'
        'required before optional source access' | [extraCatalog:'missing.json'] | DeclaredInputFailure.Kind.REQUIRED_SELECTION | 'topicCatalog'
        'format before access' | [topicCatalog:'missing.toml'] | DeclaredInputFailure.Kind.FORMAT | 'topicCatalog'
        'all source access before first invalid Schema' | [topicCatalog:'topics.json',extraCatalog:'missing.json'] | DeclaredInputFailure.Kind.SOURCE_ACCESS | 'extraCatalog'
    }

    private Object withPlan(Closure action) {
        Files.createDirectories(directory.resolve('lib'))
        Path jar=Files.copy(Path.of(System.getProperty('schelm.cli.diagnosticFixtures')),directory.resolve('lib/inputs.jar'))
        File source=directory.resolve('topics.json').toFile()
        source.text='{"entries":{"events":{"partitions":3}}}'
        def declaration=[type:'example.checkoutinputs.TopicCatalog',jar:'lib/inputs.jar',schemas:['example.checkoutinputs.TopicCatalog.schema.json']]
        def descriptor=ProductDescriptor.fromStruct([format:'1',representation:'compiled',runtime:'1',kind:'application',preparation:[mode:'trivial'],id:'neutral',version:'1',
            jars:['lib/inputs.jar'],roots:[application:[type:'example.checkoutinputs.CatalogApplication',jar:'lib/inputs.jar']],
            renderer:[type:'example.Renderer',jar:'lib/inputs.jar'],
            inputs:[topicCatalog:declaration+[required:true],extraCatalog:declaration+[required:false]]], 'fixture')
        String pinSource='file:///neutral/application.zip#sha256='+'a'*64
        def product=new PreparedProduct(descriptor,directory,pinSource)

        new URLClassLoader([jar.toUri().toURL()] as URL[],DeclaredInputs.classLoader).withCloseable { loader ->
            Class app=Class.forName('example.checkoutinputs.CatalogApplication',false,loader)
            action(DeclaredInputs.admit(product,app,loader), source)
        }
    }
}
