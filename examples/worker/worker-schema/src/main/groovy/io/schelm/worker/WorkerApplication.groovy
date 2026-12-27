// SPDX-License-Identifier: Apache-2.0
package io.schelm.worker

import io.schelm.api.Application
import io.schelm.api.DomainProvider
import io.schelm.api.JvmWorkload
import io.schelm.api.Kafka
import io.schelm.api.KafkaTopicDefaults
import io.schelm.api.ReadOnlyTopic
import io.schelm.api.ResourceClass
import io.schelm.api.ResourceClassDefault
import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.layer3.AutoCreate

/** Kafka contract of the small reference Worker application. */
@DSL
class WorkerKafka extends Kafka {
    /** Jobs consumed and processed by this Worker. */
    @KafkaTopicDefaults(partitions = 2)
    ReadOnlyTopic jobs
}

/**
 * Minimal second application used to qualify reusable ScHelm boundaries.
 * It deliberately requires Kafka but no database or HTTP endpoint.
 */
@DSL
class WorkerApplication extends Application {
    /** Small JVM workload independent of the Order workload policy. */
    @ResourceClassDefault(ResourceClass.LOW)
    JvmWorkload workload

    /** Technical integrations mounted below the virtual services namespace. */
    @AutoCreate
    WorkerServices services
}

/** Application-owned grouping; a Provider does not become a semantic Domain. */
@DSL
class WorkerServices extends DomainProvider {
    @AutoCreate
    WorkerKafka messaging
}
