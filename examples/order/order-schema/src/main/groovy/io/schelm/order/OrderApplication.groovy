// SPDX-License-Identifier: Apache-2.0
package io.schelm.order

import io.schelm.environment.OrderEnvironment
import io.schelm.api.*
import com.blackbuild.klum.ast.DelegatesToBuilder
import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Field
import com.blackbuild.klum.ast.FieldType
import com.blackbuild.klum.ast.Required
import com.blackbuild.klum.ast.Struct
import com.blackbuild.klum.ast.Validate
import com.blackbuild.klum.ast.layer3.AutoCreate
import com.blackbuild.klum.ast.runtime.KlumFactory

import java.time.Duration

/** Intrinsic runtime configuration owned by the Order application. */
@DSL
class OrderConfig extends ApplicationDomain {
    /** Maximum time for reserving an order before it is released. */
    @Required
    Duration reservationTimeout

    /** Largest order accepted by the application. */
    @Required
    Integer maximumOrderSize
}

/** Messaging contract of the Order application. */
@DSL
class OrderKafka extends Kafka {
    /** Topic to which new orders are written; access direction is encoded by type. */
    @KafkaTopicDefaults(partitions = 8)
    WriteOnlyTopic orderTopic

    /** Topic from which processing results are read; present in every Order schema. */
    @KafkaTopicDefaults(partitions = 4)
    ReadOnlyTopic resultTopic

    /**
     * Cancellation events produced by Order, added in the 1.1 Schema exercise.
     * Defaults to two partitions; deployments may select one through four.
     */
    @KafkaTopicDefaults(partitions = 2)
    WriteOnlyTopic cancellationTopic

    /**
     * Temporary validation; KlumAST #799 delivered field constraints and
     * #807 tracks combined annotations.
     */
    @Validate
    void orderTopicPartitionsMustBeWithinSupportedEnvelope() {
        assert orderTopic == null || orderTopic.partitions in 5..10 :
            'orderTopic partitions must be between 5 and 10'
    }

    /** Keeps cancellation throughput within the application's supported range. */
    @Validate
    void cancellationTopicPartitionsMustBeWithinSupportedEnvelope() {
        assert cancellationTopic == null || cancellationTopic.partitions in 1..4 :
            'cancellationTopic partitions must be between 1 and 4'
    }
}

/** PostgreSQL access roles required by the Order application. */
@DSL
class OrdersDatabase extends Postgres {
    /** Schema migration access, resolved separately from runtime credentials. */
    @AutoCreate
    DdlAccess migration

    /** Ordinary application data access. */
    @AutoCreate
    DmlAccess runtime
}

/**
 * Concrete application schema for the Order reference application.
 * It declares semantic requirements and contains no Kubernetes resources,
 * secret names, or resolved infrastructure coordinates.
 */
@DSL
class OrderApplication extends Application {
    /**
     * One concrete deployment context selected before rendering.
     * The link retains the exact completed Environment supplied by the binding
     * step; the EnvironmentProvider itself is not part of this Schema.
     */
    @Required
    @Field(FieldType.LINK)
    OrderEnvironment environment

    /**
     * Creates this application only after its concrete deployment Environment
     * has been selected and completed.
     */
    static class Factory extends KlumFactory.Unkeyed<OrderApplication> {
        Factory() {
            super(OrderApplication)
        }

        /** Creates an Environment-bound application without additional input. */
        OrderApplication ForEnvironment(OrderEnvironment environment) {
            ForEnvironment(environment) {}
        }

        /**
         * Creates an Environment-bound application and applies application
         * input in the same root lifecycle.
         */
        OrderApplication ForEnvironment(
            OrderEnvironment environment,
            @DelegatesToBuilder(OrderApplication) Closure<?> applicationInput
        ) {
            With(environment: environment, applicationInput)
        }
    }

    /** JVM workload with an application-specific ResourceClass default. */
    @ResourceClassDefault(ResourceClass.MEDIUM)
    JvmWorkload workload

    /** Intrinsic Order runtime configuration, explicitly supplied by the Model. */
    @Required
    @Struct.Required
    OrderConfig config

    /** Kafka interaction contract. */
    @FactBinding
    OrderKafka messaging

    /** Schema-fixed database access contract. */
    @FactBinding
    OrdersDatabase database

    /** Schema-fixed public HTTP endpoint. */
    @HttpEndpointDefaults(port = 8080)
    PublicApi api
}
