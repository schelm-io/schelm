// SPDX-License-Identifier: Apache-2.0
import io.schelm.renderscript.Requires
import io.schelm.supplier.KafkaTopics
import io.schelm.manifests.strimzi.topic.KafkaTopic

assert KafkaTopics.protectionDomain.codeSource.location.path.endsWith('/REFERENCE_SUPPLIER_JAR')

@Requires('standard-supplier/kafka-topics') KafkaTopics projection
for (view in projection.rows) {
    render(KafkaTopic) {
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
