// SPDX-License-Identifier: Apache-2.0
import io.schelm.targets.yaml.ManifestYaml

// Supplier owns the configuration contract; the Application projects its completed subtree.
String applicationYaml = ManifestYaml.dump(app.settings.springConfig)
return ManifestYaml.dump([apiVersion: 'v1', kind: 'ConfigMap',
    metadata: [name: 'example', namespace: 'example'],
    data: [image: app.settings.image, region: platform.region,
           message: "${prefix}/${supplier}".toString(), label: app.label,
           'application.yaml': applicationYaml]])
