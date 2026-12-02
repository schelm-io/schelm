// SPDX-License-Identifier: Apache-2.0
package io.schelm.keycloak

import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Field
import com.blackbuild.klum.ast.FieldType
import com.blackbuild.klum.ast.Required
import com.blackbuild.klum.ast.Struct
import io.schelm.api.Application
import io.schelm.api.ResourceClass

@DSL
class KeycloakApplication extends Application {
    @Required @Field(FieldType.LINK)
    KeycloakEnvironment environment

    @Required @Struct.Required
    ResourceClass resourceClass
}
