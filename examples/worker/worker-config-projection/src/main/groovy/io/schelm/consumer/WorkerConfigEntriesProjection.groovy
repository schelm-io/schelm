// SPDX-License-Identifier: Apache-2.0
package io.schelm.consumer

import io.schelm.worker.WorkerApplication
import io.schelm.worker.WorkerKafka
import groovy.transform.CompileStatic

/** Maps a completed Worker application to configuration for its unchanged process. */
@CompileStatic
final class WorkerConfigEntriesProjection {
    private WorkerConfigEntriesProjection() {}

    static Map<String, String> from(WorkerApplication application, Map<String, String> topicNames) {
        Map<String, WorkerKafka> domains = application.getAllDomains(WorkerKafka)
        if (domains.size() != 1) {
            throw new IllegalArgumentException("Worker configuration requires exactly one WorkerKafka Domain; found ${domains.keySet()}")
        }
        WorkerKafka messaging = domains.values().iterator().next()
        [
            WORKER_APPLICATION_VERSION: application.version,
            WORKER_ENVIRONMENT: application.environment.name,
            KAFKA_BOOTSTRAP_SERVERS: messaging.facts.bootstrapServers,
            KAFKA_JOBS_TOPIC: topicNames['jobs'],
            KAFKA_JOBS_TOPIC_PARTITIONS: messaging.jobs.partitions.toString()
        ]
    }
}
