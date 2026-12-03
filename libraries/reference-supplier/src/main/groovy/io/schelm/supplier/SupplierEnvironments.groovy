// SPDX-License-Identifier: Apache-2.0
package io.schelm.supplier

import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Required
import io.schelm.api.EnvironmentDefinition
import io.schelm.ops.OpsEnvironment

/** One complete concrete Environment input, including Supplier-owned typed platform values. */
@DSL class SupplierEnvironments implements EnvironmentDefinition {
    Map<String, SupplierEnvironment> environments
}
@DSL class SupplierEnvironment extends OpsEnvironment {
    SupplierPlatform platform
}
@DSL class SupplierPlatform {
    @Required String zone
}
