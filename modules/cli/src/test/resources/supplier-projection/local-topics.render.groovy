// SPDX-License-Identifier: Apache-2.0
import io.schelm.renderexec.RunKey
import io.schelm.supplier.KafkaTopics
import io.schelm.targets.pinned.KafkaTopic

@Override
Set<RunKey<?>> requires() { [KafkaTopics.TOPICS] as Set }

assert KafkaTopics.TOPICS.name() == 'standard-supplier/kafka-topics'
assert KafkaTopics.TOPICS.type().is(KafkaTopics)
assert KafkaTopics.protectionDomain.codeSource.location.path.endsWith('/schelm-reference-supplier-0.1.0-SNAPSHOT.jar')

for (view in this.shared.require(KafkaTopics.TOPICS).rows) {
    render(KafkaTopic) {
        apiVersion 'kafka.strimzi.io/v1'
        kind 'KafkaTopic'
        metadata {
            name view.resourceName
            labels 'strimzi.io/cluster': view.clusterName
            annotations 'example.io/topic-renderer': 'checkout'
        }
        spec {
            topicName view.topicName
            partitions view.partitions
            replicas view.replicas
        }
    }
}
