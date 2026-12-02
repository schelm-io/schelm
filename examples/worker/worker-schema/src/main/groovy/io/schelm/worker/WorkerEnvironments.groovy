// SPDX-License-Identifier: Apache-2.0
package io.schelm.worker

import io.schelm.supplier.SupplierEnvironment
import io.schelm.api.EnvironmentDefinition
import io.schelm.api.ModelFileLoader
import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Field
import com.blackbuild.klum.ast.FieldType
import com.blackbuild.klum.ast.Required
import com.blackbuild.klum.ast.runtime.KlumFactory

/** Operations input for Worker, which needs no application-specific Environment subtype. */
@DSL
class WorkerEnvironments implements EnvironmentDefinition {
    @Required
    @Field(FieldType.LINK)
    EnvironmentDefinition sourceEnvironments

    Map<String, SupplierEnvironment> environments

    static class Factory extends KlumFactory.Unkeyed<WorkerEnvironments> {
        Factory() { super(WorkerEnvironments) }

        WorkerEnvironments ForBase(EnvironmentDefinition source, File script) {
            ModelFileLoader.composeEnvironments(WorkerEnvironments, source, script)
        }
    }
}
