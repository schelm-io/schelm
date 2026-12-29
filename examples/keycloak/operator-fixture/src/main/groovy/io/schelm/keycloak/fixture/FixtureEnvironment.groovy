// SPDX-License-Identifier: Apache-2.0
package io.schelm.keycloak.fixture

import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Required
import io.schelm.api.Environment
import io.schelm.binding.Provides
import io.schelm.keycloak.contract.KeycloakDatabase
import io.schelm.keycloak.contract.KeycloakDeploymentFact
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank

@DSL
class FixtureEnvironment extends Environment {
    @Required KeycloakTarget keycloak
}

@DSL
@Provides(value = 'keycloak', type = KeycloakDeploymentFact)
class KeycloakTarget extends KeycloakDeploymentFact {
    @NotBlank String namespace
    @NotBlank String hostname
    @NotBlank String tlsSecret
    @NotBlank String operatorVersion
    @Required @Min(1) Integer replicas
    @Required KeycloakDatabase database
}
