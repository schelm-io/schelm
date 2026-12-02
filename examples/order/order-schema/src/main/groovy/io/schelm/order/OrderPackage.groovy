// SPDX-License-Identifier: Apache-2.0
package io.schelm.order

import io.schelm.environment.OrderEnvironments
import io.schelm.api.PackageMetadata

/** Static Package entry point until descriptor loading is implemented. */
final class OrderPackage {
    static final PackageMetadata METADATA = new PackageMetadata('order-service', [
        application: OrderApplication.name,
        environment: OrderEnvironments.name
    ])

    private OrderPackage() {}
}
