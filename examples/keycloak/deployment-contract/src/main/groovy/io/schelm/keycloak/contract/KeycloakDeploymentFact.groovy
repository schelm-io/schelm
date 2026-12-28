// SPDX-License-Identifier: Apache-2.0
package io.schelm.keycloak.contract

import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Required
import io.schelm.api.Fact
import io.schelm.api.SecretReference
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank

/** Target details needed to prepare a Keycloak deployment. */
@DSL
abstract class KeycloakDeploymentFact extends Fact {
    abstract String getNamespace()
    abstract String getHostname()
    abstract String getTlsSecret()
    abstract String getOperatorVersion()
    abstract Integer getReplicas()
    abstract KeycloakDatabase getDatabase()
}

/** Connection coordinates and credential references for the selected database. */
@DSL
class KeycloakDatabase {
    @NotBlank String host
    @NotBlank String databaseName
    @Required @Min(1) @Max(65535) Integer port
    @Required SecretReference usernameSecret
    @Required SecretReference passwordSecret
}
