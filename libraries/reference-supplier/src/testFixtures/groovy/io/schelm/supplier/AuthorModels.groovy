// SPDX-License-Identifier: Apache-2.0
package io.schelm.supplier

import io.schelm.api.KafkaCredentialManagement

/** Fresh completed values for the Supplier's own neutral Application; no provider file is required. */
final class AuthorModels {
    static SupplierEnvironment environment() {
        SupplierEnvironment.Create.With('test') {
            platform { zone 'west' }
            messaging {
                bootstrapServers 'kafka.example:9093'
                clusterName 'neutral'
                topicReplicas 1
                explicitTopicNaming(deadLetter: 'events.DLT')
                userNaming '{application}-{environment}-kafka'
                credentialManagement KafkaCredentialManagement.PLATFORM_GENERATED
            }
        }
    }

    static NeutralApplication application(SupplierEnvironment selected = environment(), Map values = [:]) {
        // Environment is a LINK: pass the completed selected instance through the ordinary Builder.
        NeutralApplication.Create.With([environment: selected, version: '1'] + values) {}
    }
}
