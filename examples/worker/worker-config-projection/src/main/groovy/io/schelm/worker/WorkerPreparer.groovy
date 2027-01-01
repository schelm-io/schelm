// SPDX-License-Identifier: Apache-2.0
package io.schelm.worker

import io.schelm.api.*
import io.schelm.renderer.JointPreparer
import io.schelm.supplier.KafkaService
import io.schelm.supplier.SupplierKafkaProjection

final class WorkerPreparer implements JointPreparer<WorkerApplication, Environment> {
    @Override
    WorkerPreparedView prepare(PackageMetadata metadata, WorkerApplication application, Environment environment, FactBindings bindings) {
        def services = SupplierKafkaProjection.prepareServices(metadata, environment, bindings.view(KafkaService, 'services'))
        new WorkerPreparedView(application, environment, services)
    }
}
