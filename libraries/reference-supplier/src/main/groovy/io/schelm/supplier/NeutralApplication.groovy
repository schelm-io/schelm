// SPDX-License-Identifier: Apache-2.0
package io.schelm.supplier

import com.blackbuild.klum.ast.*
import io.schelm.api.*

/** Neutral reusable application contract for the two separately assembled Supplier consumers. */
@DSL class NeutralApplication extends Application {
    @Required @Field(FieldType.LINK) SupplierEnvironment environment
    @FactBinding NeutralKafka messaging
    SupplierOptionalOutput optionalOutput
    Map<String, String> config
}
@DSL class NeutralKafka extends Kafka {
    @KafkaTopicDefaults(partitions = 1) WriteOnlyTopic deadLetter
}

@DSL class SupplierOptionalOutput {
    boolean enabled = false
    String value
}
