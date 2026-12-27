// SPDX-License-Identifier: Apache-2.0
package io.schelm.consumer

import io.schelm.worker.WorkerRenderData
import io.schelm.targets.yaml.ManifestYaml
import groovy.transform.CompileStatic

/** Application-owned Spring configuration, reusable as a local file or ConfigMap data. */
@CompileStatic
final class WorkerConfigEntriesProjection {
    private WorkerConfigEntriesProjection() {}

    /**
     * Embeds the same application.yaml used by local application tests.
     * @param application checked Worker render data
     * @return the ConfigMap data with one application.yaml entry
     */
    static Map<String, String> from(WorkerRenderData application) {
        ['application.yaml': applicationYaml(application)]
    }

    /**
     * Renders completed Worker inputs as one Spring Boot configuration document.
     * @param application checked Worker render data
     * @return application.yaml text suitable for a local file or mounted ConfigMap
     */
    static String applicationYaml(WorkerRenderData application) {
        def messaging = application.services.messaging
        Map<String, String> topicNames = messaging.names
        ManifestYaml.dump([
            spring: [kafka: ['bootstrap-servers': messaging.bootstrapServers]],
            worker: [
                'application-version': application.version,
                environment: application.environmentName,
                messaging: [jobs: [name: topicNames['jobs'], partitions: messaging.topics['jobs'].partitions]]
            ]
        ])
    }
}
