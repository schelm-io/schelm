// SPDX-License-Identifier: Apache-2.0
import io.schelm.renderscript.Requires
import io.schelm.supplier.KafkaResourceMetadata
import io.schelm.supplier.KafkaTopicView
import io.schelm.supplier.KafkaTopics
import io.schelm.manifests.strimzi.topic.KafkaTopic

@Requires('standard-supplier/kafka-topics') KafkaTopics projection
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
