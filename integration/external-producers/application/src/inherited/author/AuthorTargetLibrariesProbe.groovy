// SPDX-License-Identifier: Apache-2.0
import example.supplier.SupplierDeployment
import io.schelm.renderplan.InputRoot
import io.schelm.manifests.kubernetes.configuration.ConfigMap
import io.schelm.testing.ScriptRenderTest
import io.schelm.testing.YamlDocuments

import java.nio.file.Files
import java.nio.file.Path

Path supplierJar = Path.of(args[0])
Path manifestsJar = Path.of(args[1])
assert !Files.isSameFile(supplierJar, manifestsJar)
def loader = getClass().classLoader

def renderer = new ScriptRenderTest(loader, [(SupplierDeployment): supplierJar, (ConfigMap): manifestsJar])
Path inherited = Path.of(getClass().protectionDomain.codeSource.location.toURI()).parent.parent
def prepared = renderer.prepare(new InputRoot('author-fixture', inherited),
    ['render/deployment.render.groovy', 'author/config-map.render.groovy'], [])
def snapshot = prepared.render([:], 'application.yaml', 'test-workloads', [], [])
def documents = YamlDocuments.documents(YamlDocuments.artifact(snapshot, 'application.yaml'))
assert documents.size() == 2
assert documents.find { it.kind == 'Deployment' }.metadata.name == 'inventory'
assert documents.find { it.kind == 'ConfigMap' }.data == [mode: 'test']

try {
    new ScriptRenderTest(loader, [(SupplierDeployment): manifestsJar, (ConfigMap): manifestsJar])
    throw new AssertionError('Author fixture accepted the wrong owner for SupplierDeployment')
} catch (IllegalArgumentException failure) {
    assert failure.message.contains(SupplierDeployment.name)
    assert failure.message.contains('explicitly declared fixture target owner')
}
