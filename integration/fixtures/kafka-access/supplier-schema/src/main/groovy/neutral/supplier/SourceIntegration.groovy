// SPDX-License-Identifier: Apache-2.0
package neutral.supplier

import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.layer3.AutoCreate
import io.schelm.api.*

/** Reusable semantic library: no custom ACL or KafkaUser projection. */
@DSL class DeadLetterTopic extends WriteOnlyTopic {}
@DSL class SourcePrefix extends ReadOnlyTopic {}
@DSL class ControlTopic extends ReadWriteTopic {}

@DSL class SourceKafka extends Kafka {
    @KafkaTopicDefaults(partitions = 3) DeadLetterTopic deadLetter
    @AutoCreate ReadOnlyTopic existing
    @AutoCreate SourcePrefix source
    @KafkaTopicDefaults(partitions = 1) ControlTopic control
}
