// SPDX-License-Identifier: Apache-2.0
package io.schelm.keycloak

import io.schelm.api.Application
import io.schelm.api.Environment
import io.schelm.api.EnvironmentProvider
import io.schelm.api.ModelFileLoader
import io.schelm.api.PackageMetadata
import io.schelm.api.ResourceClassDefinition
import io.schelm.api.SecretReference
import io.schelm.renderer.ApplicationPackageRenderer
import io.schelm.renderer.PackageRenderContext
import io.schelm.renderer.KubernetesArtifacts
import io.schelm.renderer.RenderOutput
import io.schelm.targets.yaml.KubernetesDuplicateCheck
import io.schelm.renderer.KubernetesResource
import io.schelm.renderer.KubernetesYamlRenderer
import groovy.transform.CompileStatic

@CompileStatic
final class KeycloakPackageRenderer implements ApplicationPackageRenderer {
    private static final Map<String, String> API_VERSIONS = [
        '26.4.7': 'v2alpha1',
        '26.6.4': 'v2beta1'
    ].asImmutable()

    @Override
    RenderOutput render(PackageMetadata metadata, Environment environment, Application application, PackageRenderContext context) {
        KeycloakApplication keycloak = (KeycloakApplication) application
        KeycloakEnvironment target = (KeycloakEnvironment) environment
        String apiVersion = API_VERSIONS[keycloak.version]
        if (apiVersion == null || target.operatorVersion != keycloak.version) {
            throw new IllegalArgumentException(
                "Package '${metadata.id}' Environment '${target.name}' cannot pair Keycloak " +
                "'${keycloak.version}' with Operator '${target.operatorVersion}'. " +
                "Select matching versions from ${API_VERSIONS.keySet()}."
            )
        }

        ResourceClassDefinition sizing = target.resolveResourceClass(keycloak.resourceClass)
        if (!sizing.cpu || !sizing.memory) {
            throw new IllegalArgumentException(
                "Environment '${target.name}' must define CPU and memory for ${keycloak.resourceClass}."
            )
        }
        KeycloakDatabase database = target.database
        Map<String, Object> resources = [requests: [cpu: sizing.cpu, memory: sizing.memory]]
        if (sizing.maxMemory) {
            resources.limits = [memory: sizing.maxMemory]
        }
        Map<String, Object> document = [
            apiVersion: "k8s.keycloak.org/${apiVersion}".toString(),
            kind: 'Keycloak',
            metadata: [name: metadata.id, namespace: target.namespace],
            spec: [
                image: "quay.io/keycloak/keycloak:${keycloak.version}".toString(),
                instances: target.replicas,
                db: [
                    vendor: 'postgres', host: database.host, port: database.port,
                    database: database.databaseName,
                    usernameSecret: secretRef(database.usernameSecret),
                    passwordSecret: secretRef(database.passwordSecret)
                ],
                http: [tlsSecret: target.tlsSecret],
                hostname: [hostname: target.hostname],
                resources: resources
            ]
        ]
        String yaml = KubernetesYamlRenderer.render({ document } as KubernetesResource)
        def scopes = [(new KubernetesDuplicateCheck.GroupKind('k8s.keycloak.org', 'Keycloak')): KubernetesDuplicateCheck.Scope.NAMESPACED]
        KubernetesArtifacts.single('application.yaml', yaml, new KubernetesDuplicateCheck.Inputs(scopes, null), context, getClass().name)
    }

    private static Map<String, String> secretRef(SecretReference reference) {
        [name: reference.name, key: reference.key]
    }
}
