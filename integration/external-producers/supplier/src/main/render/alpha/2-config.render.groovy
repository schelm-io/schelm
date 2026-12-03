// SPDX-License-Identifier: Apache-2.0
import io.schelm.renderexec.RunKey
import io.schelm.targets.pinned.ConfigMap
import example.supplier.SharedMessage

@Override
Set<RunKey<?>> requires() { [SharedMessage.MESSAGE] as Set }

SharedMessage message = this.shared.require(SharedMessage.MESSAGE)
assert message.class.is(SharedMessage)
assert new File(message.class.protectionDomain.codeSource.location.toURI()).name.startsWith('example-supplier-')
render(ConfigMap) {
    apiVersion 'v1'; kind 'ConfigMap'
    metadata { name 'alpha' }
    data([message: message.text()])
}
