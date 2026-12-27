// SPDX-License-Identifier: Apache-2.0
package io.schelm.supplier

/** Supplier-owned enriched subtree. The consumer may supply any checked implementation. */
interface KafkaServicesData {
    KafkaRenderInputs getMessaging()
}
