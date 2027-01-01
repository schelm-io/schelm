// SPDX-License-Identifier: Apache-2.0
package io.schelm.worker

import io.schelm.api.Environment
import io.schelm.projection.*
import io.schelm.binding.Provides
import io.schelm.supplier.KafkaRenderInputs
import io.schelm.supplier.KafkaServicesData

@Canvas
final class WorkerPreparedView implements WorkerRenderData, KafkaServicesData {
    @Donor WorkerApplication application
    @Donor Environment environment
    @Donor KafkaServicesData services

    @From({ application }) @Wrap(members = ['getVersion']) private WorkerApplication source
    @From({ environment.name }) String environmentName

    @Provides
    WorkerRenderData workerConfiguration() { this }

    @Override
    KafkaRenderInputs getMessaging() { services.messaging }
}
