// SPDX-License-Identifier: Apache-2.0
package io.schelm.worker

import io.schelm.api.Environment
import io.schelm.projection.*
import io.schelm.renderscript.Provides
import io.schelm.supplier.KafkaRenderInputs
import io.schelm.supplier.KafkaServicesData

@Canvas
final class WorkerAppOp implements WorkerRenderData {
    @Donor WorkerApplication application
    @Donor Environment environment
    @Donor KafkaServicesData services

    @From({ application }) @Wrap(members = ['getVersion']) private WorkerApplication source
    @From({ environment.name }) String environmentName

    @Provides
    WorkerRenderData workerConfiguration() { this }

    @Provides('standard-supplier/kafka-inputs')
    KafkaRenderInputs messagingInput() { services.messaging }
}
