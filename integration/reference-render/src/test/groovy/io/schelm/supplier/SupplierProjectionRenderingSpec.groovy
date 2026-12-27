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
        def application = ReferenceInputs.application('order')
        def messaging = application.messaging
        def topic = messaging.orderTopic
        def facts = selected.messaging
        def naming = messaging.topicNaming
        def priorValues = [application.version, application.config.maximumOrderSize, topic.partitions,
            facts.bootstrapServers, selected.messaging.userNaming]
        Path destination = temporary.resolve('published')
        def publisher = new ArtifactPublisher(destination)

        when:
        def snapshot = render(selected, application, producer == 'compiled' ? '''
import io.schelm.supplier.CompiledProjectionProducer
@io.schelm.renderscript.Requires io.schelm.order.OrderRenderData order
def input = CompiledProjectionProducer.from(metadata, order)
''' : adhoc('kafkaEnabled true; topics = kafka.managedTopics.rows; user kafka.user'))
        publisher.publish(snapshot, [])

        then:
        String expected = Files.readString(Path.of(System.getProperty('schelm.projectionGoldenDirectory'), stage + '.yaml'))
        snapshot.artifacts().size() == 1
        snapshot.artifacts().first().content() == expected
        Files.readString(destination.resolve('application.yaml')) == expected
        !application.hasProperty('environment')
        application.messaging.is(messaging)
        messaging.orderTopic.is(topic)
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
        def application = ReferenceInputs.application('order')
        when:
        def snapshot = render(selected, application, adhoc(selection), selection != 'kafkaEnabled false')
        def documents = snapshot.artifacts().first().content().split('(?m)^---$').findAll { !it.isBlank() }
            .collect { new YamlSlurper().parseText(it) }
        then:
        documents*.kind == kinds
        new YamlSlurper().parseText(documents.first().data['application.yaml']).order['application-version'] == '1.4.2'
        documents.every { it.metadata.annotations['schelm.io/deployment-id'] == 'acme-order' }
        where:
        selection                                             | kinds
        'kafkaEnabled false'                                  | ['ConfigMap']
        'kafkaEnabled true; topics = []; user kafka.user'       | ['ConfigMap', 'KafkaUser']
    }

    def 'invalid enabled or undecided projection fails before publishing #selection'() {
        given:
        def selected = ReferenceInputs.orderEnvironments(ReferenceInputs.sharedEnvironments()).environments.test
        def application = ReferenceInputs.application('order')
        Path destination = Files.createDirectory(temporary.resolve('published'))
        Files.writeString(destination.resolve('previous.yaml'), 'previous complete output')
        def publisher = new ArtifactPublisher(destination)
        when:
        def snapshot = render(selected, application, adhoc(selection), selection != 'kafkaEnabled false')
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
        'kafkaEnabled true; topics = ["invalid"]; user kafka.user'        | 'KafkaTopicView'
    }

    private def render(def selected, def application, String entry, boolean kafka = true) {
        def loader = getClass().classLoader
        Path scripts = Files.createTempDirectory(temporary, 'scripts')
        Files.writeString(scripts.resolve('projection.render.groovy'), '''
import io.schelm.renderscript.Provides
import io.schelm.supplier.KafkaTopicBatch
import io.schelm.supplier.KafkaTopics
import io.schelm.renderer.StrimziKafkaUser
import io.schelm.supplier.SupplierKafkaProjection
import supplier.render.SupplierRender

''' + entry + (kafka ? '''
@Provides(value = 'standard-supplier/kafka-topics', type = KafkaTopics)
KafkaTopicBatch topicBatch = new KafkaTopicBatch(input.topics)
@Provides('standard-supplier/kafka-user') StrimziKafkaUser kafkaUser = input.user
''' : '') + '''
SupplierRender.renderConfig(this, input)
''')
        Path supplier = Path.of(System.getProperty('schelm.renderSources'), 'order/render')
        def entries = ['projection.render.groovy']
        if (kafka) entries += ['2-kafka.render.groovy', '3-kafka-user.render.groovy']
        (entries.tail() + 'SupplierRender.groovy').each { name ->
            Files.copy(supplier.resolve(name), scripts.resolve(name))
        }
        def descriptor = new ZipFile(System.getProperty('schelm.product.order')).withCloseable { zip ->
            ProductDescriptor.read(zip.getInputStream(zip.getEntry('package.yaml')).bytes, 'projection experiment')
        }
        def targets = ReferenceInputs.targetOwners(descriptor)
        def context = new PackageRenderContext(null, targets, scripts,
            entries, ['SupplierRender.groovy'], 'projection-experiment', null,
            'order-workloads', loader, ReferenceInputs.prepare('order', selected, application))
        def output = new ScriptPackageRenderer(descriptor, targets, loader)
            .render(ReferenceInputs.metadata('order'), selected, application, context)
        RenderPipeline.finish(output, [], [new KubernetesOwnership(new KubernetesOwnership.Context(
            'acme-order', 'order-service', '0.1.0-SNAPSHOT', selected.name)).step()])
    }

    private static String adhoc(String selection) {
        '''
import io.schelm.supplier.SupplierRenderInput
import io.schelm.consumer.OrderConfigEntriesProjection
import io.schelm.renderer.ConfigMapProjection
// Only this text changes. The Adhoc author implements no class and rebuilds no Application.
@io.schelm.renderscript.Requires io.schelm.order.OrderRenderData order
def kafka = order.messaging
String configName = ConfigMapProjection.runtimeName(metadata.id)
Map entries = OrderConfigEntriesProjection.from(order)
def input = SupplierRenderInput.Create.With {
    configMapName configName
    configEntries = entries
    ''' + selection + '''
}
'''
    }
}
