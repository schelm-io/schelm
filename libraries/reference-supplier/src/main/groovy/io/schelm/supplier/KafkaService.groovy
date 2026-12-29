// SPDX-License-Identifier: Apache-2.0
package io.schelm.supplier

import io.schelm.api.DomainProvider
import io.schelm.api.Kafka
import io.schelm.api.KafkaFacts
import io.schelm.binding.FromModel
import io.schelm.binding.Requires
import io.schelm.projection.Canvas
import io.schelm.projection.Donor
import io.schelm.projection.From

/** The original Supplier provider and its selected Kafka connection. */
@Canvas
final class KafkaService {
    @Donor @FromModel DomainProvider provider
    /** Broker and topic provisioning information for the Supplier's messaging Domain. */
    @Donor @Requires('messaging') KafkaFacts messaging

    @From({ SupplierKafkaProjection.requireKafka(provider).value }) Kafka domain
}
