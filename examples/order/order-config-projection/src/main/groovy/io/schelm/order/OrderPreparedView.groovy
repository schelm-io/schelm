// SPDX-License-Identifier: Apache-2.0
package io.schelm.order

import io.schelm.api.Environment
import io.schelm.projection.*
import io.schelm.binding.Provides
import io.schelm.supplier.KafkaRenderInputs

@Canvas
final class OrderPreparedView implements OrderRenderData {
    @Donor OrderSettings settings
    @Donor Environment environment
    @Donor KafkaRenderInputs messaging

    @From({ settings }) @Wrap(members = ['getApplication', 'getVersion', 'getConfig', 'getDatabase']) private OrderSettings order
    @From({ environment.name }) String environmentName

    @Provides
    OrderRenderData orderConfiguration() { this }
}
