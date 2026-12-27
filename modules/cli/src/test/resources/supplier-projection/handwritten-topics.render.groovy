// SPDX-License-Identifier: Apache-2.0
import io.schelm.renderscript.Provides
import io.schelm.renderscript.Requires
import groovy.transform.TupleConstructor
import io.schelm.renderer.KafkaTopicAdmission
import io.schelm.supplier.KafkaRenderInputs
import io.schelm.supplier.KafkaTopicView
import io.schelm.supplier.KafkaTopics

@TupleConstructor
final class LocalTopicView implements KafkaTopicView {
    final String resourceName, topicName, clusterName
    final Integer partitions, replicas
    final Map<String, String> labels, annotations
}

@TupleConstructor
final class LocalTopics implements KafkaTopics {
    final List<KafkaTopicView> rows
}

@Requires('standard-supplier/kafka-inputs') KafkaRenderInputs input
def rows = KafkaTopicAdmission.map(input.domain, input.facts, input.names, input.context) { resource, name, topic, facts, context ->
    new LocalTopicView(resource, name, facts.clusterName, topic.partitions, facts.topicReplicas, context.labels, context.annotations)
}
@Provides(value = 'standard-supplier/kafka-topics', type = KafkaTopics) LocalTopics projection = new LocalTopics(rows)
