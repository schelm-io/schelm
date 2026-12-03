// SPDX-License-Identifier: Apache-2.0
import io.schelm.renderexec.RunKey
import io.schelm.targets.pinned.ConfigMap

@Override
Set<RunKey<?>> requires() { [new RunKey('private-leaf/message', String)] as Set }

String message = this.shared.require(new RunKey('private-leaf/message', String))
render(ConfigMap) {
    apiVersion 'v1'; kind 'ConfigMap'
    metadata { name 'beta' }
    data([message: message])
}
