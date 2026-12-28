// SPDX-License-Identifier: Apache-2.0
package io.schelm.keycloak

import io.schelm.api.ResourceClassDefinition

interface KeycloakRenderData {
    KeycloakApplication getApplication()
    KeycloakEnvironment getEnvironment()
    String getApiVersion()
    ResourceClassDefinition getSizing()
}
