// SPDX-License-Identifier: Apache-2.0
package io.schelm.supplier

import io.schelm.demo.ReferenceInputs
import io.schelm.artifact.ArtifactPublisher
import io.schelm.distribution.ProductDescriptor
import io.schelm.postprocess.RenderPipeline
import io.schelm.renderexec.RenderExecutionException
import io.schelm.renderer.PackageRenderContext
import io.schelm.renderer.ScriptPackageRenderer
import io.schelm.targets.yaml.KubernetesOwnership
import groovy.yaml.YamlSlurper
import spock.lang.Specification
import spock.lang.TempDir

import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipFile

/** Test-only experiment against the current Supplier text, completed inputs and fixed CLI references. */
class SupplierProjectionRenderingSpec extends Specification {
    @TempDir Path temporary

    def 'the #producer producer reproduces every fixed #stage byte through ownership and publication'() {
        given:
        def selected = ReferenceInputs.orderEnvironments(ReferenceInputs.sharedEnvironments()).environments[stage]
        def application = ReferenceInputs.application('order', selected)
        def messaging = application.messaging
        def topic = messaging.orderTopic
        def facts = messaging.facts
        def naming = messaging.topicNaming
        def priorValues = [application.version, application.config.maximumOrderSize, topic.partitions,
            facts.bootstrapServers, selected.messaging.userNaming]
        Path destination = temporary.resolve('published')
        def publisher = new ArtifactPublisher(destination)

        when:
        def snapshot = render(application, producer == 'compiled' ? '''
import io.schelm.supplier.CompiledProjectionProducer
import supplier.render.SupplierRender
SupplierRender.render(this, CompiledProjectionProducer.from(metadata, environment, model))
''' : adhoc('kafkaEnabled true; topics = kafka.topics; user kafka.user'))
        publisher.publish(snapshot, [])

        then:
        String expected = Files.readString(Path.of(System.getProperty('schelm.projectionGoldenDirectory'), stage + '.yaml'))
        snapshot.artifacts().size() == 1
        snapshot.artifacts().first().content() == expected
        Files.readString(destination.resolve('application.yaml')) == expected
        application.environment.is(selected)
        application.messaging.is(messaging)
        messaging.orderTopic.is(topic)
        messaging.facts.is(facts)
        messaging.topicNaming.is(naming)
        facts.is(selected.messaging)
        [application.version, application.config.maximumOrderSize, topic.partitions,
            facts.bootstrapServers, selected.messaging.userNaming] == priorValues

        when:
        application.version = 'mutation'
        then:
        thrown(ReadOnlyPropertyException)
        when:
        selected.messaging.clusterName = 'mutation'
        then:
        thrown(ReadOnlyPropertyException)

        where:
        producer   | stage
        'compiled' | 'test'
        'compiled' | 'prod'
        'adhoc'    | 'test'
        'adhoc'    | 'prod'
    }

    def 'explicitly disabled and valid empty enabled Kafka retain their distinct output contracts'() {
        given:
        def selected = ReferenceInputs.orderEnvironments(ReferenceInputs.sharedEnvironments()).environments.test
        def application = ReferenceInputs.application('order', selected)
        when:
        def snapshot = render(application, adhoc(selection))
        def documents = snapshot.artifacts().first().content().split('(?m)^---$').findAll { !it.isBlank() }
            .collect { new YamlSlurper().parseText(it) }
        then:
        documents*.kind == kinds
        documents.first().data.ORDER_APPLICATION_VERSION == '1.4.2'
        documents.every { it.metadata.annotations['schelm.io/deployment-id'] == 'acme-order' }
        where:
        selection                                             | kinds
        'kafkaEnabled false'                                  | ['ConfigMap']
        'kafkaEnabled true; topics = []; user kafka.user'       | ['ConfigMap', 'KafkaUser']
    }

    def 'invalid enabled or undecided projection fails before publishing #selection'() {
        given:
        def selected = ReferenceInputs.orderEnvironments(ReferenceInputs.sharedEnvironments()).environments.test
        def application = ReferenceInputs.application('order', selected)
        Path destination = Files.createDirectory(temporary.resolve('published'))
        Files.writeString(destination.resolve('previous.yaml'), 'previous complete output')
        def publisher = new ArtifactPublisher(destination)
        when:
        def snapshot = render(application, adhoc(selection))
        publisher.publish(snapshot, [])
        then:
        Exception failure = thrown()
        failure.cause instanceof RenderExecutionException
        failure.cause.phase() == RenderExecutionException.Phase.SCRIPT
        failure.cause.cause.toString().contains(diagnostic)
        Files.readString(destination.resolve('previous.yaml')) == 'previous complete output'
        !Files.exists(destination.resolve('application.yaml'))
        !Files.exists(temporary.resolve('.published.schelm-staging'))
        where:
        selection                                                       | diagnostic
        ''                                                              | 'explicitly enable or disable'
        'kafkaEnabled null'                                             | 'explicitly enable or disable'
        'kafkaEnabled true'                                             | 'resolved topics and user'
        'kafkaEnabled true; topics = []; user null'                      | 'resolved topics and user'
        'kafkaEnabled true; topics = null; user kafka.user'              | 'resolved topics and user'
        'kafkaEnabled "invalid"'                                        | 'kafkaEnabled'
        'kafkaEnabled true; topics = ["invalid"]; user kafka.user'        | 'StrimziKafkaTopic'
    }

    private def render(def application, String entry) {
        def loader = getClass().classLoader
        Path targets = Path.of(System.getProperty('schelm.targets'))
        Path scripts = Files.createTempDirectory(temporary, 'scripts')
        Files.writeString(scripts.resolve('projection.render.groovy'), entry)
        // The unchanged authoritative Supplier helper, copied from the assembled current product.
        Path supplier = Path.of(System.getProperty('schelm.renderSources'), 'order/render/SupplierRender.groovy')
        Files.copy(supplier, scripts.resolve('SupplierRender.groovy'))
        def descriptor = new ZipFile(System.getProperty('schelm.product.order')).withCloseable { zip ->
            ProductDescriptor.read(zip.getInputStream(zip.getEntry('package.yaml')).bytes, 'projection experiment')
        }
        def context = new PackageRenderContext(null, targets, scripts,
            ['projection.render.groovy'], ['SupplierRender.groovy'], 'projection-experiment', null,
            'order-workloads', loader)
        def output = new ScriptPackageRenderer(descriptor, targets, loader)
            .render(ReferenceInputs.metadata('order'), application.environment, application, context)
        RenderPipeline.finish(output, [], [new KubernetesOwnership(new KubernetesOwnership.Context(
            'acme-order', 'order-service', '0.1.0-SNAPSHOT', application.environment.name)).step()])
    }

    private static String adhoc(String selection) {
        '''
import io.schelm.supplier.SupplierKafkaProjection
import io.schelm.supplier.SupplierRenderInput
import io.schelm.consumer.OrderConfigEntriesProjection
import io.schelm.renderer.ConfigMapProjection
import supplier.render.SupplierRender

// Only this text changes. The Adhoc author implements no class and rebuilds no Application.
Map kafka = SupplierKafkaProjection.resolve(metadata, environment, model)
String configName = ConfigMapProjection.runtimeName(metadata.id)
Map entries = OrderConfigEntriesProjection.from(model, kafka.names)
SupplierRender.render(this, SupplierRenderInput.Create.With {
    configMapName configName
    configEntries = entries
    ''' + selection + '''
})
'''
    }
}
