// SPDX-License-Identifier: Apache-2.0
package io.schelm.supplier

import io.schelm.api.*
import io.schelm.renderer.AppOpPreparer

/** Default composition for Packages with one Supplier-owned Kafka contract. */
final class KafkaAppOpPreparer implements AppOpPreparer<Application, Environment> {
    @Override
    KafkaServicesData prepare(PackageMetadata metadata, Application application, Environment environment) {
        FactBindings bindings = FactBindings.forPackage(environment, metadata.id)
        KafkaServicesData services = SupplierKafkaProjection.prepareServices(metadata, environment, application, bindings)
        bindings.verifyAllAssignmentsClaimed()
        services
    }
}
