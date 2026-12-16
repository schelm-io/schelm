// SPDX-License-Identifier: Apache-2.0
package io.schelm.consumer

import io.schelm.ops.OpsEnvironment
import io.schelm.worker.WorkerApplication
import groovy.yaml.YamlSlurper
import spock.lang.Specification
import spock.lang.TempDir

class WorkerApplicationYamlSpec extends Specification {
    @TempDir File directory

    def 'Worker maps the selected #stage and topic override without flattening scalar types'() {
        given:
        def environment = OpsEnvironment.Create.With(stage) {
            messaging { bootstrapServers "kafka-$stage:9093" }
        }
        def application = WorkerApplication.Create.ForEnvironment(environment) {
            version '0.1.0'
            workload { replicas 1 }
            services { messaging { jobs { partitions 3 } } }
        }

        when:
        def text = WorkerConfigEntriesProjection.applicationYaml(application, [jobs: 'Existing.Jobs'])
        def data = WorkerConfigEntriesProjection.from(application, [jobs: 'Existing.Jobs'])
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
