// SPDX-License-Identifier: Apache-2.0
import io.schelm.renderexec.RunKey
import io.schelm.supplier.KafkaResourceMetadata
import io.schelm.supplier.KafkaTopicView
import io.schelm.supplier.KafkaTopics
import io.schelm.targets.pinned.KafkaTopic

@Override
Set<RunKey<?>> requires() { [KafkaTopics.TOPICS] as Set }

KafkaTopics projection = this.shared.require(KafkaTopics.TOPICS)
for (KafkaTopicView view : projection.rows) {
    def resolved = new KafkaResourceMetadata(view.labels, view.annotations, view.clusterName)
    render(KafkaTopic) {
        apiVersion 'kafka.strimzi.io/v1'; kind 'KafkaTopic'
        metadata {
            name view.resourceName
            labels resolved.labels
            if (resolved.annotations) annotations resolved.annotations
        }
        spec {
            topicName view.topicName
            partitions view.partitions
            replicas view.replicas
        }
    }
}
