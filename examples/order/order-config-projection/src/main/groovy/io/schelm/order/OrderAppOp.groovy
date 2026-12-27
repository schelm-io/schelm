// SPDX-License-Identifier: Apache-2.0
package io.schelm.order

import io.schelm.api.PostgresFacts
import io.schelm.environment.OrderEnvironment
import io.schelm.projection.*
import io.schelm.renderscript.Provides
import io.schelm.supplier.KafkaRenderInputs

@Canvas
final class OrderAppOp implements OrderRenderData {
    @Donor OrderApplication application
    @Donor OrderEnvironment environment
    @Donor PostgresFacts database
    @Donor KafkaRenderInputs messaging

    @From({ application }) @Wrap(members = ['getVersion']) private OrderApplication source
    @From({ application.config }) OrderConfig config
    @From({ environment.name }) String environmentName

    @Provides
    OrderRenderData orderConfiguration() { this }

    @Provides('standard-supplier/kafka-inputs')
    KafkaRenderInputs messagingInput() { messaging }
}
