// SPDX-License-Identifier: Apache-2.0
package supplier.render

import io.schelm.renderer.StrimziKafkaUser
import io.schelm.renderer.StrimziKafkaAcl
import io.schelm.manifests.kubernetes.ConfigMap
import io.schelm.manifests.strimzi.KafkaTopic
import io.schelm.manifests.strimzi.KafkaUser
import io.schelm.manifests.strimzi.KafkaUserAclOperation

import io.schelm.renderscript.RenderScript
import io.schelm.supplier.KafkaResourceMetadata

/** Shared ConfigMap and KafkaUser target authoring. */
final class SupplierRender {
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

    static void renderUser(RenderScript script, StrimziKafkaUser user) {
        def resolved = new KafkaResourceMetadata(user.labels, user.annotations, user.clusterName)
        script.render(KafkaUser) {
            apiVersion 'kafka.strimzi.io/v1'; kind 'KafkaUser'
            metadata {
                name user.resourceName
                labels resolved.labels
                if (resolved.annotations) annotations resolved.annotations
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
