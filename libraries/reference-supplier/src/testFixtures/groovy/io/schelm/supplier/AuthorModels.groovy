// SPDX-License-Identifier: Apache-2.0
package io.schelm.supplier


import io.schelm.ops.OpsEnvironment
import io.schelm.api.FactBindings
import io.schelm.api.KafkaCredentialManagement
import io.schelm.api.PackageMetadata
import io.schelm.renderer.PreparedAppOp
import io.schelm.runtime.AppOpPreparation

/** Fresh completed values for the Supplier's own neutral Application; no provider file is required. */
final class AuthorModels {
    static OpsEnvironment environment() {
        OpsEnvironment.Create.With('test') {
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

    static NeutralApplication application(Map values = [:]) {
        NeutralApplication.Create.With([version: '1'] + values) {}
    }

    static PreparedAppOp prepare(NeutralApplication app, OpsEnvironment selected) {
        AppOpPreparation.prepare(new NeutralAppOpPreparer(), new PackageMetadata('neutral', [:]),
            app, selected, FactBindings.forPackage(selected, 'neutral', null), AuthorModels.classLoader)
    }
}
