// SPDX-License-Identifier: Apache-2.0
package io.schelm.order

import io.schelm.api.PostgresFacts
import io.schelm.supplier.KafkaServicesData

interface OrderRenderData extends KafkaServicesData {
    String getVersion()
    String getEnvironmentName()
    OrderConfig getConfig()
    PostgresFacts getDatabase()
}
