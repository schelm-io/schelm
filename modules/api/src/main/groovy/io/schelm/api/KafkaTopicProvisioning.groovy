// SPDX-License-Identifier: Apache-2.0
package io.schelm.api

import com.blackbuild.klum.ast.Validate

/** Intrinsic provisioning contract for managed Kafka topics and external selectors. */
interface KafkaTopicProvisioning {
    KafkaTopicManagement getManagement()
    KafkaTopicPattern getPattern()
    Integer getPartitions()

    @Validate
    public static class Rules {
        private final KafkaTopicProvisioning topic

        public Rules(KafkaTopicProvisioning topic) {
            this.topic = topic
        }

        public void provisioningContract() {
            assert topic.management != KafkaTopicManagement.MANAGED || topic.pattern == KafkaTopicPattern.LITERAL :
                'managed Kafka topics require LITERAL pattern; PREFIX selectors must be EXTERNAL'
            assert topic.management != KafkaTopicManagement.MANAGED || topic.partitions != null :
                'managed Kafka topics require partitions'
            assert topic.pattern != KafkaTopicPattern.PREFIX || topic.partitions == null :
                'PREFIX selectors cannot declare partitions'
        }
    }
}
