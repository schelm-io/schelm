// SPDX-License-Identifier: Apache-2.0
package io.schelm.supplier

/** Fields read by the maintained KafkaTopic Builder. */
interface KafkaTopicView {
    String getResourceName()
    String getTopicName()
    String getClusterName()
    Integer getPartitions()
    Integer getReplicas()
    Map<String, String> getLabels()
    Map<String, String> getAnnotations()
}
