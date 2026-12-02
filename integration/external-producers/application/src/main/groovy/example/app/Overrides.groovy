// SPDX-License-Identifier: Apache-2.0
package example.app

import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Field
import com.blackbuild.klum.ast.FieldType
import com.blackbuild.klum.ast.Required
import io.schelm.api.EnvironmentDefinition
import example.ops.Platform

/** Separate typed override root; its generated resource is derived by the producer. */
@DSL class Overrides implements EnvironmentDefinition {
    @Required @Field(FieldType.LINK) EnvironmentDefinition sourceEnvironments
    Map<String, Platform> environments
}
