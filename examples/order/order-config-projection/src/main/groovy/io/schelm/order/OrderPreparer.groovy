// SPDX-License-Identifier: Apache-2.0
package io.schelm.order

import io.schelm.api.*
import io.schelm.environment.OrderEnvironment
import io.schelm.renderer.AppOpPreparer
import io.schelm.supplier.SupplierKafkaProjection

final class OrderPreparer implements AppOpPreparer<OrderApplication, OrderEnvironment> {
    @Override
    OrderAppOp prepare(PackageMetadata metadata, OrderApplication application, OrderEnvironment environment) {
        FactBindings bindings = FactBindings.forPackage(environment, metadata.id)
        PostgresFacts database = bindings.require('database', 'database', application.database, PostgresFacts, 'database')
        def messaging = SupplierKafkaProjection.prepare(metadata, environment, application, bindings)
        bindings.verifyAllAssignmentsClaimed()
        new OrderAppOp(application, environment, database, messaging)
    }
}
