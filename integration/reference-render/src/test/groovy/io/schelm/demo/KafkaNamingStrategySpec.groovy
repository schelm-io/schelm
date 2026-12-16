// SPDX-License-Identifier: Apache-2.0
package io.schelm.demo

import io.schelm.api.Application
import io.schelm.api.Environment
import io.schelm.api.Kafka
import io.schelm.api.EnvironmentProvider
import io.schelm.api.ExplicitNamingStrategy
import io.schelm.api.PackageMetadata
import io.schelm.api.TemplateNamingStrategy
import io.schelm.consumer.OrderConfigEntriesProjection
import io.schelm.consumer.WorkerConfigEntriesProjection
import io.schelm.ops.OpsEnvironment
import io.schelm.order.OrderApplicationAssembler
import io.schelm.order.OrderPackage
import io.schelm.worker.WorkerApplicationAssembler
import io.schelm.worker.WorkerPackage
import groovy.yaml.YamlSlurper
import spock.lang.Specification
import spock.lang.Unroll

/** Exercises published Schemas, real Operations Models, and the shared render flow. */
class KafkaNamingStrategySpec extends Specification {
    @Unroll
    def '#applicationName in #stage links the Fact strategy and shares its names across all outputs'() {
        given:
        OpsEnvironment source = environment(stage)
        Application application = materialize(applicationName, source)
        Map<String, String> expected = logicalTopics(applicationName).collectEntries {
            [(it): "${metadata(applicationName).id}-$it".toString()]
        }

        expect:
        kafka(application).topicNaming.is(kafka(application).facts.topicNaming)
        kafka(application).resolveTopicNames(application.environment, metadata(applicationName).id) == expected
        outputsUseNames(applicationName, application, expected)
        source.messaging.topicNaming.template == '{application}-{topic}'

        where:
        applicationName | stage
        'order'         | 'test'
        'order'         | 'prod'
        'worker'        | 'test'
        'worker'        | 'prod'
    }

    @Unroll
    def '#applicationName can use explicit names as its Environment Fact default'() {
        given:
        Map<String, String> names = explicitNames(applicationName)
        OpsEnvironment source = environment('test')
        OpsEnvironment selected = io.schelm.supplier.SupplierEnvironment.Create.With(copyFrom: source, source.name) {
            messaging {
                topicNaming ExplicitNamingStrategy.Create.AsBuilder().With { delegate.names names }
            }
        }
        Application application = materialize(applicationName, selected)

        expect:
        kafka(application).topicNaming instanceof ExplicitNamingStrategy
        kafka(application).topicNaming.is(kafka(application).facts.topicNaming)
        outputsUseNames(applicationName, application, names)
        source.messaging.topicNaming instanceof TemplateNamingStrategy

        where:
        applicationName << ['order', 'worker']
    }

    @Unroll
    def '#applicationName in #stage composes a local template using Environment Facts and topic data'() {
        given:
        OpsEnvironment source = environment(stage)
        Application application = materialize(applicationName, source) {
            messaging {
                topicNaming(TemplateNamingStrategy) {
                    template '{environment}-{cluster}-{application}-{topic}-{partitions}'
                }
            }
        }
        Map<String, String> expected = kafka(application).topics.collectEntries { logicalName, topic ->
            [(logicalName): "$stage-${source.messaging.clusterName}-${metadata(applicationName).id}-$logicalName-${topic.partitions}".toString()]
        }

        expect:
        !kafka(application).topicNaming.is(kafka(application).facts.topicNaming)
        kafka(application).facts.topicNaming.template == '{application}-{topic}'
        outputsUseNames(applicationName, application, expected)
        source.messaging.topicNaming.template == '{application}-{topic}'

        where:
        applicationName | stage
        'order'         | 'test'
        'order'         | 'prod'
        'worker'        | 'test'
        'worker'        | 'prod'
    }

    @Unroll
    def '#applicationName in #stage composes an explicit Domain override without changing Facts'() {
        given:
        OpsEnvironment source = environment(stage)
        Map<String, String> names = explicitNames(applicationName)
        Application application = materialize(applicationName, source) {
            messaging {
                topicNaming(ExplicitNamingStrategy) { delegate.names names }
            }
        }

        expect:
        kafka(application).topicNaming instanceof ExplicitNamingStrategy
        !kafka(application).topicNaming.is(kafka(application).facts.topicNaming)
        outputsUseNames(applicationName, application, names)
        source.messaging.topicNaming instanceof TemplateNamingStrategy

        where:
        applicationName | stage
        'order'         | 'test'
        'order'         | 'prod'
        'worker'        | 'test'
        'worker'        | 'prod'
    }

    @Unroll
    def '#applicationName can link an existing Domain strategy without copying it'() {
        given:
        Map<String, String> names = explicitNames(applicationName)
        ExplicitNamingStrategy shared = ExplicitNamingStrategy.Create.With { delegate.names names }
        Application application = materialize(applicationName, environment('test')) {
            messaging { topicNaming shared }
        }

        expect:
        kafka(application).topicNaming.is(shared)
        outputsUseNames(applicationName, application, names)
        shared.names == names

        where:
        applicationName << ['order', 'worker']
    }

    @Unroll
    def '#applicationName rejects incomplete explicit overrides rather than using the Fact template'() {
        given:
        Application application = materialize(applicationName, environment('test')) {
            messaging {
                topicNaming(ExplicitNamingStrategy) { names unrelatedTopic: 'somewhere-else' }
            }
        }

        when:
        kafka(application).resolveTopicNames(application.environment, metadata(applicationName).id)

        then:
        IllegalArgumentException error = thrown()
        logicalTopics(applicationName).any { error.message.contains("'$it'") }
        error.message.contains("Environment 'test'")

        where:
        applicationName << ['order', 'worker']
    }

    def 'unknown template placeholders report the offending naming rule'() {
        given:
        Application application = materialize('worker', environment('test')) {
            messaging {
                topicNaming(TemplateNamingStrategy) { template '{application}-{unknown}' }
            }
        }

        when:
        kafka(application).resolveTopicNames(application.environment, WorkerPackage.METADATA.id)

        then:
        IllegalArgumentException error = thrown()
        error.message.contains("'{unknown}'")
        error.message.contains('topic naming template')
    }

    def 'competing managed declarations report all logical topics sharing one physical identity'() {
        given:
        Application application = materialize('order', environment('test')) {
            messaging {
                topicNaming(TemplateNamingStrategy) { template 'same-name' }
            }
        }

        when:
        kafka(application).resolveTopicNames(application.environment, OrderPackage.METADATA.id)

        then:
        IllegalArgumentException error = thrown()
        logicalTopics('order').every { error.message.contains("'$it'") }
        error.message.contains('competing managed declarations')
        error.message.contains('Model ') && error.message.contains('construction ')
        error.message.contains("same Kafka topic name 'same-name'")
    }

    def 'a strategy cannot return a blank physical name'() {
        given:
        Application application = materialize('worker', environment('test')) {
            messaging {
                topicNaming(TemplateNamingStrategy) { template ' ' }
            }
        }

        when:
        kafka(application).resolveTopicNames(application.environment, WorkerPackage.METADATA.id)

        then:
        IllegalArgumentException error = thrown()
        error.message.contains("blank name for topic 'jobs'")
        error.message.contains("Environment 'test'")
    }

    private static OpsEnvironment environment(String stage) {
        ReferenceInputs.sharedEnvironments().environments[stage] as OpsEnvironment
    }

    private static Application materialize(
        String applicationName,
        Environment selected,
        Closure<?> input = {}
    ) {
        applicationName == 'order'
            ? OrderApplicationAssembler.materialize(selected, 'postgres-audit.database.svc', 5432,
                ReferenceInputs.applicationSource('order'), input)
            : WorkerApplicationAssembler.materialize(selected, ReferenceInputs.applicationSource('worker')) {
                services input
            }
    }

    private static Kafka kafka(Application application) {
        Map<String, Kafka> domains = application.getAllDomains(Kafka)
        assert domains.size() == 1
        domains.values().first()
    }

    private static PackageMetadata metadata(String applicationName) {
        applicationName == 'order' ? OrderPackage.METADATA : WorkerPackage.METADATA
    }

    private static List<String> logicalTopics(String applicationName) {
        applicationName == 'order' ? ['orderTopic', 'resultTopic', 'cancellationTopic'] : ['jobs']
    }

    private static Map<String, String> explicitNames(String applicationName) {
        logicalTopics(applicationName).collectEntries { [(it): "Existing.$it".toString()] }
    }

    private static boolean outputsUseNames(
        String applicationName,
        Application application,
        Map<String, String> names
    ) {
        String yaml = ReferenceInputs.rendered(applicationName, application)
        List<Map> documents = yaml.split('(?m)^---$').findAll { !it.isBlank() }.collect {
            new YamlSlurper().parseText(it) as Map
        }
        Map data = new YamlSlurper().parseText(documents.find { it.kind == 'ConfigMap' }.data['application.yaml'])[applicationName].messaging
        Map<String, String> keys = applicationName == 'order'
            ? [orderTopic: 'order-topic', resultTopic: 'result-topic', cancellationTopic: 'cancellation-topic']
            : [jobs: 'jobs']
        assert keys.every { logicalName, key -> data[key].name == names[logicalName] }
        List<Map> topics = documents.findAll { it.kind == 'KafkaTopic' }
        assert topics*.spec*.topicName.toSet() == names.values().toSet()
        assert topics.size() == names.size()
        assert topics.every { it.metadata.name ==~ '[a-z0-9][a-z0-9.-]*' }
        List<Map> acls = documents.find { it.kind == 'KafkaUser' }.spec.authorization.acls
        assert acls.findAll { it.resource.type == 'topic' }*.resource*.name.toSet() == names.values().toSet()
        true
    }
}
