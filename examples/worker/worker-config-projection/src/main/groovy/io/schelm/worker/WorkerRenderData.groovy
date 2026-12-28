// SPDX-License-Identifier: Apache-2.0
package io.schelm.worker

import io.schelm.supplier.KafkaServicesData

interface WorkerRenderData {
    String getVersion()
    String getEnvironmentName()
    KafkaServicesData getServices()
}
