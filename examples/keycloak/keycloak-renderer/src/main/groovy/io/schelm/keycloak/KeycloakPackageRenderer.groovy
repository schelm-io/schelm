// SPDX-License-Identifier: Apache-2.0
package io.schelm.keycloak

import io.schelm.api.Application
import io.schelm.api.Environment
import io.schelm.api.PackageMetadata
import io.schelm.api.ResourceClassDefinition
import io.schelm.api.SecretReference
import io.schelm.keycloak.contract.KeycloakDatabase
import io.schelm.keycloak.contract.KeycloakDeploymentFact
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
    @Override
    RenderOutput render(PackageMetadata metadata, Environment environment, Application application, PackageRenderContext context) {
        KeycloakRenderData view = context.requirePreparedView(KeycloakRenderData)
        KeycloakApplication keycloak = view.application
        KeycloakDeploymentFact target = view.target
        String apiVersion = view.apiVersion
        ResourceClassDefinition sizing = view.sizing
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
