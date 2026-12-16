// SPDX-License-Identifier: Apache-2.0
package io.schelm.demo

import io.schelm.api.EnvironmentProvider
import io.schelm.api.ExplicitNamingStrategy
import io.schelm.api.WriteOnlyTopic
import io.schelm.consumer.OrderConfigEntriesProjection
import io.schelm.ops.OpsEnvironment
import io.schelm.order.OrderApplication
import io.schelm.order.OrderApplicationAssembler
import io.schelm.order.OrderPackage
import io.schelm.renderexec.RenderExecutionException
import io.schelm.renderscript.PackageScriptFailure
import groovy.yaml.YamlSlurper
import spock.lang.Specification

/** Upgrades the Application Package while retaining the existing Operations Models. */
class OrderEvolutionSpec extends Specification {
    def 'existing #stage input renders the new topic with Schema and Fact defaults'() {
        given:
        OpsEnvironment selected = environment(stage)
        OrderApplication application = materialize(selected)
        List<Map> documents = documents(application)
        String name = 'order-service-cancellationTopic'
        Map config = new YamlSlurper().parseText(documents.find { it.kind == 'ConfigMap' }.data['application.yaml'])
        Map topic = documents.find { it.kind == 'KafkaTopic' && it.spec.topicName == name }

        expect:
        // The same file recipe still provides its original process version and values.
        application.version == '1.4.2'
        application.workload.replicas == 2
        application.config.maximumOrderSize == 100
        application.messaging.topics.keySet() == ['orderTopic', 'resultTopic', 'cancellationTopic'] as Set
        application.messaging.cancellationTopic instanceof WriteOnlyTopic
        application.messaging.cancellationTopic.partitions == 2
        application.messaging.topicNaming.is(application.messaging.facts.topicNaming)
        config.order.messaging['order-topic'].name == 'order-service-orderTopic'
        config.order.messaging['result-topic'].name == 'order-service-resultTopic'
        config.order.messaging['cancellation-topic'].name == name
        config.order.messaging['cancellation-topic'].partitions == 2
        topic.spec.partitions == 2
        topic.spec.replicas == selected.messaging.topicReplicas
        topic.metadata.labels['strimzi.io/cluster'] == selected.messaging.clusterName
        documents.count { it.kind == 'KafkaTopic' } == 3
        documents.size() == 5
        topicAcl(documents, name).operations == ['Write', 'Describe']
        selected.messaging.topicNaming.template == '{application}-{topic}'
        !selected.properties.containsKey('auditDatabase')

        where:
        stage << ['test', 'prod']
    }

    def '#stage can override the new topic partitions and explicitly name all topics'() {
        given:
        OpsEnvironment selected = environment(stage)
        OrderApplication application = materialize(selected) {
            messaging {
                cancellationTopic { partitions 4 }
                topicNaming(ExplicitNamingStrategy) {
                    names orderTopic: 'Existing.Orders', resultTopic: 'Existing.Results',
                        cancellationTopic: 'Existing.Cancellations'
                }
            }
        }
        List<Map> documents = documents(application)
        Map config = new YamlSlurper().parseText(documents.find { it.kind == 'ConfigMap' }.data['application.yaml'])
        Map topic = documents.find {
            it.kind == 'KafkaTopic' && it.spec.topicName == 'Existing.Cancellations'
        }

        expect:
        config.order.messaging['order-topic'].name == 'Existing.Orders'
        config.order.messaging['result-topic'].name == 'Existing.Results'
        config.order.messaging['cancellation-topic'].name == 'Existing.Cancellations'
        config.order.messaging['cancellation-topic'].partitions == 4
        topic.spec.partitions == 4
        topicAcl(documents, 'Existing.Cancellations').operations == ['Write', 'Describe']
        selected.messaging.topicNaming.template == '{application}-{topic}'

        where:
        stage << ['test', 'prod']
    }

    def 'old explicit #location mapping in #stage identifies the missing new topic during rendering'() {
        given:
        OpsEnvironment selected = environment(stage)
        Map<String, String> previousNames = [orderTopic: 'Existing.Orders', resultTopic: 'Existing.Results']
        if (location == 'Fact') {
            selected = io.schelm.supplier.SupplierEnvironment.Create.With(copyFrom: selected, stage) {
                messaging {
                    topicNaming ExplicitNamingStrategy.Create.AsBuilder().With { names previousNames }
                }
            }
        }
        OrderApplication application = materialize(selected) {
            if (location == 'Domain') {
                messaging {
                    topicNaming(ExplicitNamingStrategy) { names previousNames }
                }
            }
        }

        when:
        documents(application)

        then:
        PackageScriptFailure failure = thrown()
        def execution = failure.cause
        execution instanceof RenderExecutionException
        execution.phase() == RenderExecutionException.Phase.SCRIPT
        execution.source().relativePath() == 'prepare-kafka-inputs.render.groovy'
        String diagnostic = execution.cause.message
        diagnostic.contains("No explicit Kafka topic name for application 'order-service', topic 'cancellationTopic'")
        diagnostic.contains("Environment '$stage'")
        diagnostic.contains('Configured topics: orderTopic, resultTopic')

        where:
        location | stage
        'Fact'   | 'test'
        'Fact'   | 'prod'
        'Domain' | 'test'
        'Domain' | 'prod'
    }

    private static OpsEnvironment environment(String stage) {
        ReferenceInputs.sharedEnvironments().environments[stage] as OpsEnvironment
    }

    private static OrderApplication materialize(OpsEnvironment selected, Closure<?> input = {}) {
        OrderApplicationAssembler.materialize(selected, "postgres-audit-${selected.name}.database.svc", 5432,
            ReferenceInputs.applicationSource('order'), input)
    }

    private static List<Map> documents(OrderApplication application) {
        String yaml = ReferenceInputs.rendered('order', application)
        yaml.split('(?m)^---$').findAll { !it.isBlank() }.collect {
            new YamlSlurper().parseText(it) as Map
        }
    }

    private static Map topicAcl(List<Map> documents, String name) {
        documents.find { it.kind == 'KafkaUser' }.spec.authorization.acls.find {
            it.resource.type == 'topic' && it.resource.name == name
        } as Map
    }
}
