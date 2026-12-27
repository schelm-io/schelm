// SPDX-License-Identifier: Apache-2.0
package io.schelm.supplier

import io.schelm.api.DomainProvider
import io.schelm.projection.Canvas
import io.schelm.projection.Donor

@Canvas
final class KafkaServicesView implements KafkaServicesData {
    @Donor DomainProvider provider
    @Donor KafkaRenderInputs messaging
}
