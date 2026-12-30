// SPDX-License-Identifier: Apache-2.0
import io.schelm.api.PostgresFacts
import io.schelm.binding.Requires
import io.schelm.manifests.kubernetes.configuration.ConfigMap

@Requires('records/archive') PostgresFacts archive
@Requires('records/primary') PostgresFacts primary
if (Boolean.getBoolean('schelm.qualify.noRendererExecution'))
    throw new IllegalStateException('Archived renderer tripwire')
String applicationName = model.name
String archiveHost = archive.host
String primaryHost = primary.host
render(ConfigMap) {
    metadata { name applicationName }
    data([archiveHost: archiveHost, primaryHost: primaryHost])
}
