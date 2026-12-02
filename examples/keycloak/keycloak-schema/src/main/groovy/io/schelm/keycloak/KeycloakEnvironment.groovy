// SPDX-License-Identifier: Apache-2.0
package io.schelm.keycloak

import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Field
import com.blackbuild.klum.ast.FieldType
import com.blackbuild.klum.ast.Required
import io.schelm.api.Environment
import io.schelm.api.EnvironmentDefinition
import io.schelm.api.SecretReference
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank

/** Operations input for a Keycloak instance. */
@DSL
class KeycloakEnvironment extends Environment {
    @NotBlank String namespace
    @NotBlank String hostname
    @NotBlank String tlsSecret
    @NotBlank String operatorVersion
    @Required @Min(1) Integer replicas
    @Required KeycloakDatabase database
}

@DSL
class KeycloakDatabase {
    @NotBlank String host
    @NotBlank String databaseName
    @Required @Min(1) @Max(65535) Integer port
    @Required SecretReference usernameSecret
    @Required SecretReference passwordSecret
}

@DSL
class KeycloakEnvironments implements EnvironmentDefinition {
    @Required @Field(FieldType.LINK)
    EnvironmentDefinition sourceEnvironments

    Map<String, KeycloakEnvironment> environments
}
