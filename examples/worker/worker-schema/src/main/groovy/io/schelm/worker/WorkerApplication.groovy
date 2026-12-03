// SPDX-License-Identifier: Apache-2.0
package io.schelm.worker

import io.schelm.api.Application
import io.schelm.api.DomainProvider
import io.schelm.api.FactBinding
import io.schelm.api.JvmWorkload
import io.schelm.api.Kafka
import io.schelm.api.KafkaTopicDefaults
import io.schelm.api.ReadOnlyTopic
import io.schelm.api.ResourceClass
import io.schelm.api.ResourceClassDefault
import io.schelm.ops.OpsEnvironment
import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.DelegatesToBuilder
import com.blackbuild.klum.ast.Field
import com.blackbuild.klum.ast.FieldType
import com.blackbuild.klum.ast.Required
import com.blackbuild.klum.ast.Owner
import com.blackbuild.klum.ast.layer3.AutoCreate
import com.blackbuild.klum.ast.runtime.KlumFactory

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
    /** Selected shared Operations Environment. */
    @Required
    @Field(FieldType.LINK)
    OpsEnvironment environment

    static class Factory extends KlumFactory.Unkeyed<WorkerApplication> {
        Factory() {
            super(WorkerApplication)
        }

        WorkerApplication ForEnvironment(OpsEnvironment environment) {
            ForEnvironment(environment) {}
        }

        WorkerApplication ForEnvironment(
            OpsEnvironment environment,
            @DelegatesToBuilder(WorkerApplication) Closure<?> applicationInput
        ) {
            With(environment: environment, applicationInput)
        }
    }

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
    /**
     * Explicit Schema policy: use the root Worker's selected Environment.
     * KlumAST retargets this Model-typed converter to the active Builder.
     * OWNER runs before FactBinding's AUTO_LINK phase; virtual paths have no role
     * in this relationship or the conventional messaging Fact selection.
     */
    @Owner(root = true, converter = { WorkerApplication app -> app.environment })
    OpsEnvironment environment

    @FactBinding
    WorkerKafka messaging
}
