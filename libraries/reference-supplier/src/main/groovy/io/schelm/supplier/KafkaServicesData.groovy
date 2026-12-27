// SPDX-License-Identifier: Apache-2.0
package io.schelm.supplier

import io.schelm.renderscript.Provides

/** Supplier-owned enriched subtree. The consumer may supply any checked implementation. */
interface KafkaServicesData {
    @Provides('standard-supplier/kafka-inputs')
    KafkaRenderInputs getMessaging()
}
