// SPDX-License-Identifier: Apache-2.0
package io.schelm.worker

import io.schelm.api.*
import io.schelm.renderer.AppOpPreparer
import io.schelm.supplier.KafkaService
import io.schelm.supplier.SupplierKafkaProjection

final class WorkerPreparer implements AppOpPreparer<WorkerApplication, Environment> {
    @Override
    WorkerAppOp prepare(PackageMetadata metadata, WorkerApplication application, Environment environment, FactBindings bindings) {
        def services = SupplierKafkaProjection.prepareServices(metadata, environment, bindings.view(KafkaService, 'services'))
        new WorkerAppOp(application, environment, services)
    }
}
