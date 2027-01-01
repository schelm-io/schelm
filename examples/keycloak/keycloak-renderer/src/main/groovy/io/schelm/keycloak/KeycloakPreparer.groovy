// SPDX-License-Identifier: Apache-2.0
package io.schelm.keycloak

import groovy.transform.CompileStatic
import groovy.transform.TupleConstructor
import io.schelm.api.Environment
import io.schelm.api.FactBindings
import io.schelm.api.PackageMetadata
import io.schelm.api.ResourceClassDefinition
import io.schelm.renderer.JointPreparer
import io.schelm.keycloak.contract.KeycloakDeploymentFact

@CompileStatic
final class KeycloakPreparer implements JointPreparer<KeycloakApplication, Environment> {
    private static final Map<String, String> API_VERSIONS = [
        '26.4.7': 'v2alpha1',
        '26.6.4': 'v2beta1'
    ].asImmutable()

    @Override
    KeycloakRenderData prepare(PackageMetadata metadata, KeycloakApplication keycloak, Environment environment, FactBindings bindings) {
        KeycloakDeploymentFact target = bindings.require('keycloakDeployment', 'keycloak', null, KeycloakDeploymentFact, null, null)
        String apiVersion = API_VERSIONS[keycloak.version]
        if (apiVersion == null || target.operatorVersion != keycloak.version) {
            throw new IllegalArgumentException(
                "Package '${metadata.id}' Environment '${environment.name}' cannot pair Keycloak " +
                "'${keycloak.version}' with Operator '${target.operatorVersion}'. " +
                "Select matching versions from ${API_VERSIONS.keySet()}."
            )
        }

        ResourceClassDefinition sizing = environment.resolveResourceClass(keycloak.resourceClass)
        if (!sizing.cpu || !sizing.memory) {
            throw new IllegalArgumentException(
                "Environment '${environment.name}' must define CPU and memory for ${keycloak.resourceClass}."
            )
        }
        new PreparedKeycloak(keycloak, target, apiVersion, sizing)
    }
}

@CompileStatic
@TupleConstructor
final class PreparedKeycloak implements KeycloakRenderData {
    final KeycloakApplication application
    final KeycloakDeploymentFact target
    final String apiVersion
    final ResourceClassDefinition sizing
}
