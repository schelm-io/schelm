// SPDX-License-Identifier: Apache-2.0
package io.schelm.consumer

import io.schelm.ops.OpsEnvironment
import io.schelm.worker.WorkerApplication
import io.schelm.worker.WorkerPreparer
import io.schelm.worker.WorkerPackage
import io.schelm.supplier.KafkaService
import groovy.yaml.YamlSlurper
import spock.lang.Specification
import spock.lang.TempDir

class WorkerApplicationYamlSpec extends Specification {
    @TempDir File directory

    def 'Worker maps the selected #stage and topic override without flattening scalar types'() {
        given:
        def environment = OpsEnvironment.Create.With(stage) {
            messaging {
                bootstrapServers "kafka-$stage:9093"
                clusterName 'kafka'
                topicReplicas 1
                userNaming '{application}'
                consumerGroupNaming '{user}-cg'
                credentialManagement io.schelm.api.KafkaCredentialManagement.PLATFORM_GENERATED
                explicitTopicNaming jobs: "Existing.Jobs"
            }
        }
        def source = WorkerApplication.Create.With {
            version '0.1.0'
            workload { replicas 1 }
            services { messaging { jobs { partitions 3 } } }
        }

        when:
        def application = new WorkerPreparer().prepare(WorkerPackage.METADATA, source, environment,
            io.schelm.api.FactBindings.forPackage(environment, WorkerPackage.METADATA.id, null)
                .withViews([services: new KafkaService(source.services, environment.messaging)]))
        def text = WorkerConfigEntriesProjection.applicationYaml(application)
        def data = WorkerConfigEntriesProjection.from(application)
        def config = new YamlSlurper().parseText(text)
        def file = new File(directory, 'application.yaml')
        file.setText(text, 'UTF-8')

        then:
        config.spring.kafka['bootstrap-servers'] == "kafka-$stage:9093"
        config.worker['application-version'] == '0.1.0'
        config.worker.environment == stage
        config.worker.messaging.jobs == [name: 'Existing.Jobs', partitions: 3]
        config.worker.messaging.jobs.partitions instanceof Integer
        data.keySet() == ['application.yaml'] as Set
        file.bytes == data['application.yaml'].getBytes('UTF-8')
        application.services.messaging.facts.is(environment.messaging)

        where:
        stage << ['test', 'prod']
    }
}
