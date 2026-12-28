// SPDX-License-Identifier: Apache-2.0
package io.schelm.keycloak

import io.schelm.api.ResourceClassDefinition
import io.schelm.keycloak.contract.KeycloakDeploymentFact

interface KeycloakRenderData {
    KeycloakApplication getApplication()
    KeycloakDeploymentFact getTarget()
    String getApiVersion()
    ResourceClassDefinition getSizing()
}
