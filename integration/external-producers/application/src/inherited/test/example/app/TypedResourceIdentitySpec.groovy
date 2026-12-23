// SPDX-License-Identifier: Apache-2.0
package example.app

import example.supplier.SupplierDeployment
import io.schelm.manifests.kubernetes.configuration.ConfigMap
import io.schelm.manifests.kubernetes.workload.Deployment
import io.schelm.renderplan.InputRoot
import io.schelm.testing.ScriptRenderTest
import io.schelm.testing.YamlDocuments
import spock.lang.Issue
import spock.lang.See
import spock.lang.Specification
import spock.lang.Tag

import java.nio.file.Files
import java.nio.file.Path

class TypedResourceIdentitySpec extends Specification {
    @Tag("documentary")
    @See("https://github.com/schelm-io/schelm/blob/main/integration/external-producers/README.md#supplier-target-inheritance")
    @Issue(["https://github.com/schelm-io/schelm/issues/86",
            "https://github.com/schelm-io/schelm-manifests/issues/22"])
    def 'derive the identity of a Supplier Deployment and a maintained ConfigMap'() {
        given:
        Path supplierJar = owner(SupplierDeployment)
        Path manifestsJar = owner(ConfigMap)
        assert !Files.isSameFile(supplierJar, manifestsJar)
        assert owner(Deployment) == manifestsJar
        assert SupplierDeployment.Create.modelType.is(SupplierDeployment)
        assert ConfigMap.Create.modelType.is(ConfigMap)
        def renderer = new ScriptRenderTest(getClass().classLoader,
            [(SupplierDeployment): supplierJar, (ConfigMap): manifestsJar])
        def prepared = renderer.prepare(new InputRoot('author-fixture', Path.of('src/inherited/render').toAbsolutePath()),
            ['deployment.render.groovy', 'config-map.render.groovy'], [])

        when:
        def snapshot = prepared.render([:], 'application.yaml', 'test-workloads', [], [])
        def documents = YamlDocuments.documents(YamlDocuments.artifact(snapshot, 'application.yaml'))

        then:
        documents.size() == 2
        documents[0] == [apiVersion: 'apps/v1', kind: 'Deployment',
            metadata: [name: 'inventory', annotations: [:]],
            spec: [replicas: 0, paused: false, selector: [matchLabels: [app: 'inventory']],
                template: [metadata: [labels: [app: 'inventory']],
                    spec: [
                        containers: [
                            [name: 'gateway', image: 'example/inventory-gateway:1',
                             volumeMounts: [[name: 'shared-truststore', mountPath: '/etc/ssl/certs']]],
                            [name: 'worker', image: 'example/inventory-worker:1',
                             volumeMounts: [[name: 'shared-truststore', mountPath: '/opt/app/truststore'],
                                            [name: 'worker-credentials', mountPath: '/opt/app/credentials', readOnly: true]]]
                        ],
                        volumes: [[name: 'shared-truststore', configMap: [name: 'platform-ca']],
                                  [name: 'worker-credentials', secret: [secretName: 'inventory-worker']]]
                    ]]]]
        documents[1] == [apiVersion: 'v1', kind: 'ConfigMap',
            metadata: [name: 'author-settings'], data: [mode: 'test']]
    }

    def 'author fixture rejects a selected Supplier class from a different target JAR'() {
        when:
        new ScriptRenderTest(getClass().classLoader, [(SupplierDeployment): owner(ConfigMap)])

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message.contains(SupplierDeployment.name)
        failure.message.contains('explicitly declared fixture target owner')
    }

    private static Path owner(Class<?> type) {
        Path.of(type.protectionDomain.codeSource.location.toURI())
    }
}
