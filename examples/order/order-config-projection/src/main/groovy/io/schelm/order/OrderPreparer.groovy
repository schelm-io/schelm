// SPDX-License-Identifier: Apache-2.0
package io.schelm.order

import io.schelm.api.*
import io.schelm.renderer.AppOpPreparer
import io.schelm.supplier.SupplierKafkaProjection

final class OrderPreparer implements AppOpPreparer<OrderApplication, Environment> {
    @Override
    OrderAppOp prepare(PackageMetadata metadata, OrderApplication application, Environment environment, FactBindings bindings) {
        PostgresFacts database = bindings.require('database', 'database', application.database, PostgresFacts, 'database')
        bindings.require('auditDatabase', 'database', application.database, PostgresFacts, 'auditDatabase')
        def messaging = SupplierKafkaProjection.prepare(metadata, environment, application, bindings)
        new OrderAppOp(application, environment, database, messaging)
    }
}
