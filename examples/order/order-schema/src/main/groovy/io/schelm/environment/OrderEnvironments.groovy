// SPDX-License-Identifier: Apache-2.0
package io.schelm.environment

import io.schelm.api.EnvironmentDefinition
import io.schelm.api.ModelFileLoader
import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Field
import com.blackbuild.klum.ast.FieldType
import com.blackbuild.klum.ast.Required
import com.blackbuild.klum.ast.runtime.KlumFactory

/** Typed Operations input root, separate from the shared base Environment provider. */
@DSL
class OrderEnvironments implements EnvironmentDefinition {
    /** Construction context is completed before this Model's lifecycle starts. */
    @Required
    @Field(FieldType.LINK)
    EnvironmentDefinition sourceEnvironments

    Map<String, OrderEnvironment> environments

    /** Supplies the completed shared input before executing the selected file. */
    static class Factory extends KlumFactory.Unkeyed<OrderEnvironments> {
        Factory() { super(OrderEnvironments) }

        OrderEnvironments ForBase(EnvironmentDefinition source, File script) {
            ModelFileLoader.composeEnvironments(OrderEnvironments, source, script)
        }
    }
}
