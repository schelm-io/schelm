// SPDX-License-Identifier: Apache-2.0
package io.schelm.order

import io.schelm.api.PackageMetadata

/** Application identity for callable examples. */
final class OrderPackage {
    static final PackageMetadata METADATA = new PackageMetadata('order-service', [
        application: OrderApplication.name
    ])

    private OrderPackage() {}
}
