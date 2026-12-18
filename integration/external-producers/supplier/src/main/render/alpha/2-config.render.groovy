// SPDX-License-Identifier: Apache-2.0
import io.schelm.renderscript.Requires
import io.schelm.manifests.kubernetes.configuration.ConfigMap
import example.supplier.SharedMessage

@Requires('example-supplier/message') SharedMessage message
assert message.class.is(SharedMessage)
assert new File(message.class.protectionDomain.codeSource.location.toURI()).name.startsWith('example-supplier-')
render(ConfigMap) {
    apiVersion 'v1'; kind 'ConfigMap'
    metadata { name 'alpha' }
    data([message: message.text()])
}
