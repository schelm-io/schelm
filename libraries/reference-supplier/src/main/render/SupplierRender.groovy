// SPDX-License-Identifier: Apache-2.0
package supplier.render

import io.schelm.renderer.StrimziKafkaTopic
import io.schelm.renderer.StrimziKafkaUser
import io.schelm.renderer.StrimziKafkaAcl
import io.schelm.targets.pinned.ConfigMap
import io.schelm.targets.pinned.KafkaTopic
import io.schelm.targets.pinned.KafkaUser
import io.schelm.targets.pinned.KafkaUserAclOperation

import io.schelm.renderscript.RenderScript

/** Target authoring for combined or separate Supplier entries. */
final class SupplierRender {
    static void render(RenderScript script, def projection) {
        renderConfig(script, projection)
        renderKafka(script, projection)
    }

    static void renderConfig(RenderScript script, def projection) {
        String configName = projection.configMapName
        Map<String, String> entries = projection.configEntries
        if (configName == null || configName.isBlank() || entries == null)
            throw new IllegalArgumentException('Supplier ConfigMap needs a name and configEntries')
        script.render(ConfigMap) {
            apiVersion 'v1'; kind 'ConfigMap'
            metadata { name configName }
            data entries
        }
    }

    static void renderKafka(RenderScript script, def projection) {
        Object kafkaEnabled = projection.kafkaEnabled
        if (!(kafkaEnabled instanceof Boolean))
            throw new IllegalArgumentException('Supplier projection must explicitly enable or disable Kafka output')
        if (!kafkaEnabled) return
        if (projection.topics == null || projection.user == null)
            throw new IllegalArgumentException('Enabled Supplier Kafka output requires resolved topics and user')
        for (StrimziKafkaTopic topic : projection.topics) {
            script.render(KafkaTopic) {
                apiVersion 'kafka.strimzi.io/v1'; kind 'KafkaTopic'
                metadata {
                    name topic.resourceName
                    labels topic.resourceLabels
                    if (!topic.annotations.isEmpty()) annotations topic.annotations
                }
                spec {
                    topicName topic.topicName
                    partitions topic.partitions
                    if (topic.replicas != null) replicas topic.replicas
                    if (!topic.config.isEmpty()) config topic.config
                }
            }
        }
        StrimziKafkaUser user = projection.user
        script.render(KafkaUser) {
            apiVersion 'kafka.strimzi.io/v1'; kind 'KafkaUser'
            metadata {
                name user.resourceName
                labels user.resourceLabels
                if (!user.annotations.isEmpty()) annotations user.annotations
            }
            spec {
                authentication {
                    type user.authenticationType
                    if (user.passwordSecretName != null) password {
                        valueFrom { secretKeyRef {
                            name user.passwordSecretName
                            key user.passwordSecretKey
                        } }
                    }
                }
                if (!user.acls.isEmpty()) authorization {
                    type 'simple'
                    acls {
                        for (StrimziKafkaAcl entry : user.acls) acl {
                            resource { type entry.resourceType; name entry.resourceName; patternType entry.patternType }
                            operations { for (String token : entry.operations) operation KafkaUserAclOperation.valueOf(token) }
                            host entry.host
                        }
                    }
                }
            }
        }
    }
}
