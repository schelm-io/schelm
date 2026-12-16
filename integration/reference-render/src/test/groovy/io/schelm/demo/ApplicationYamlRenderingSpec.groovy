// SPDX-License-Identifier: Apache-2.0
package io.schelm.demo

import io.schelm.consumer.OrderConfigEntriesProjection
import io.schelm.consumer.WorkerConfigEntriesProjection
import io.schelm.supplier.SupplierKafkaProjection
import groovy.yaml.YamlSlurper
import spock.lang.Specification
import spock.lang.TempDir

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

/** A local test file and the finished Package's ConfigMap carry one application-owned mapping. */
class ApplicationYamlRenderingSpec extends Specification {
    @TempDir Path temporary

    def '#name uses identical application.yaml for local tests and its #stage ConfigMap'() {
        given:
        def shared = ReferenceInputs.sharedEnvironments()
        def environments = name == 'order' ? ReferenceInputs.orderEnvironments(shared) : ReferenceInputs.workerEnvironments(shared)
        def application = ReferenceInputs.application(name, environments.environments[stage])
        def kafka = SupplierKafkaProjection.resolve(ReferenceInputs.metadata(name), application.environment, application)
        String localConfig = name == 'order'
            ? OrderConfigEntriesProjection.applicationYaml(application, kafka.names)
            : WorkerConfigEntriesProjection.applicationYaml(application, kafka.names)

        when:
        def yaml = ReferenceInputs.rendered(name, application)
        def documents = yaml.split('(?m)^---$').findAll { !it.isBlank() }.collect { new YamlSlurper().parseText(it) }
        def data = documents.find { it.kind == 'ConfigMap' }.data
        def file = temporary.resolve('application.yaml')
        Files.writeString(file, localConfig, StandardCharsets.UTF_8)
        def config = new YamlSlurper().parse(file.toFile())

        then:
        data.keySet() == ['application.yaml'] as Set
        Files.readAllBytes(file) == data['application.yaml'].getBytes(StandardCharsets.UTF_8)
        config.spring.kafka['bootstrap-servers'] == "kafka-bootstrap.kafka-${stage}.svc:9093"
        config[name].environment == stage
        if (name == 'order') {
            assert config.order['reservation-timeout'] == 'PT30S'
            assert config.order['maximum-order-size'] == 100
            assert config.order.database.port == 5432
            assert config.order.messaging['cancellation-topic'].name == kafka.names.cancellationTopic
        } else {
            assert config.worker.messaging.jobs.name == kafka.names.jobs
            assert config.worker.messaging.jobs.partitions == 2
        }
        application.environment.is(environments.environments[stage])

        where:
        name     | stage
        'order'  | 'test'
        'order'  | 'prod'
        'worker' | 'test'
        'worker' | 'prod'
    }
}
