// SPDX-License-Identifier: Apache-2.0
package io.schelm.order

import io.schelm.api.*
import io.schelm.renderer.JointPreparer
import io.schelm.supplier.SupplierKafkaProjection

final class OrderPreparer implements JointPreparer<OrderApplication, Environment> {
    @Override
    OrderPreparedView prepare(PackageMetadata metadata, OrderApplication application, Environment environment, FactBindings bindings) {
        OrderSettings settings = bindings.view(OrderSettings)
        def messaging = SupplierKafkaProjection.prepare(metadata, environment, application, bindings)
        new OrderPreparedView(settings, environment, messaging)
    }
}
