// SPDX-License-Identifier: Apache-2.0
package io.schelm.consumer

import io.schelm.worker.WorkerApplication
import io.schelm.worker.WorkerKafka
import io.schelm.targets.yaml.ManifestYaml
import groovy.transform.CompileStatic

/** Application-owned Spring configuration, reusable as a local file or ConfigMap data. */
@CompileStatic
final class WorkerConfigEntriesProjection {
    private WorkerConfigEntriesProjection() {}

    /**
     * Embeds the same application.yaml used by local application tests.
     * @param application completed, Environment-bound Worker Model
     * @param topicNames physical names resolved by the selected Kafka Supplier
     * @return the ConfigMap data with one application.yaml entry
     */
    static Map<String, String> from(WorkerApplication application, Map<String, String> topicNames) {
        ['application.yaml': applicationYaml(application, topicNames)]
    }

    /**
     * Renders completed Worker inputs as one Spring Boot configuration document.
     * @param application completed, Environment-bound Worker Model
     * @param topicNames physical names resolved by the selected Kafka Supplier
     * @return application.yaml text suitable for a local file or mounted ConfigMap
     */
    static String applicationYaml(WorkerApplication application, Map<String, String> topicNames) {
        Map<String, WorkerKafka> domains = application.getAllDomains(WorkerKafka)
        if (domains.size() != 1) {
            throw new IllegalArgumentException("Worker configuration requires exactly one WorkerKafka Domain; found ${domains.keySet()}")
        }
        WorkerKafka messaging = domains.values().iterator().next()
        ManifestYaml.dump([
            spring: [kafka: ['bootstrap-servers': messaging.facts.bootstrapServers]],
            worker: [
                'application-version': application.version,
                environment: application.environment.name,
                messaging: [jobs: [name: topicNames['jobs'], partitions: messaging.jobs.partitions]]
            ]
        ])
    }
}
