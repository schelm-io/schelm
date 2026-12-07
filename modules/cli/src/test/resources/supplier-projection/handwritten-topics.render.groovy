// SPDX-License-Identifier: Apache-2.0
import groovy.transform.TupleConstructor
import io.schelm.renderer.KafkaTopicAdmission
import io.schelm.renderexec.RunKey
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

@Override
Set<RunKey<?>> requires() { [KafkaRenderInputs.INPUTS] as Set }

@Override
Set<RunKey<?>> provides() { [KafkaTopics.TOPICS] as Set }

def input = this.shared.require(KafkaRenderInputs.INPUTS)
def rows = KafkaTopicAdmission.map(input.domain, input.names, input.context) { resource, name, topic, facts, context ->
    new LocalTopicView(resource, name, facts.clusterName, topic.partitions, facts.topicReplicas, context.labels, context.annotations)
}
this.shared.value(KafkaTopics.TOPICS, new LocalTopics(rows))
