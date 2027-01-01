// SPDX-License-Identifier: Apache-2.0
package io.schelm.supplier

import io.schelm.api.*
import io.schelm.renderer.JointPreparer

/** Default composition for Packages with one Supplier-owned Kafka contract. */
final class KafkaJointPreparer implements JointPreparer<Application, Environment> {
    @Override
    KafkaServicesData prepare(PackageMetadata metadata, Application application, Environment environment, FactBindings bindings) {
        KafkaServicesData services = SupplierKafkaProjection.prepareServices(metadata, environment, application, bindings)
        services
    }
}
