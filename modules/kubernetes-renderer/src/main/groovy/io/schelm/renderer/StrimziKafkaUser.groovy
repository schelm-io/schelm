// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderer

import groovy.transform.CompileStatic

/** Typed target for one Strimzi-managed Kafka client identity. */
@CompileStatic
final class StrimziKafkaUser implements KubernetesResource {
    static final String API_VERSION = 'kafka.strimzi.io/v1'

    final String resourceName
    final String clusterName
    final String authenticationType
    final String passwordSecretName
    final String passwordSecretKey
    final List<StrimziKafkaAcl> acls
    final Map<String, String> labels
    final Map<String, String> annotations

    StrimziKafkaUser(
        String resourceName,
        String clusterName,
        String authenticationType,
        Collection<StrimziKafkaAcl> acls = [],
        Map<String, String> labels = [:],
        Map<String, String> annotations = [:],
        String passwordSecretName = null,
        String passwordSecretKey = null
    ) {
        this.resourceName = requireText(resourceName, 'resourceName')
        this.clusterName = requireText(clusterName, 'clusterName')
        this.authenticationType = requireText(authenticationType, 'authenticationType')
        if ((passwordSecretName == null) != (passwordSecretKey == null)) {
            throw new IllegalArgumentException(
                'passwordSecretName and passwordSecretKey must either both be set or both be absent'
            )
        }
        this.passwordSecretName = passwordSecretName
        this.passwordSecretKey = passwordSecretKey
        this.acls = Collections.unmodifiableList(new ArrayList<>(acls))
        this.labels = Collections.unmodifiableMap(new LinkedHashMap<>(labels))
        this.annotations = Collections.unmodifiableMap(new LinkedHashMap<>(annotations))
    }

    /** Resolved labels shared by direct target authoring and the current Worker serializer. */
    Map<String, String> getResourceLabels() {
        Map<String, String> result = new LinkedHashMap<>(labels)
        result['strimzi.io/cluster'] = clusterName
        Collections.unmodifiableMap(result)
    }

    @Override
    Map<String, Object> asDocument() {

        Map<String, Object> metadata = [
            name: resourceName,
            labels: getResourceLabels()
        ] as LinkedHashMap<String, Object>
        if (!annotations.isEmpty()) {
            metadata.annotations = annotations
        }

        Map<String, Object> authentication = [type: authenticationType] as LinkedHashMap<String, Object>
        if (passwordSecretName != null) {
            authentication.password = [
                valueFrom: [
                    secretKeyRef: [
                        name: passwordSecretName,
                        key: passwordSecretKey
                    ]
                ]
            ]
        }
        Map<String, Object> spec = [authentication: authentication] as LinkedHashMap<String, Object>
        if (!acls.isEmpty()) {
            spec.authorization = [
                type: 'simple',
                acls: acls.collect { StrimziKafkaAcl acl -> acl.asDocument() }
            ]
        }

        [
            apiVersion: API_VERSION,
            kind: 'KafkaUser',
            metadata: metadata,
            spec: spec
        ] as LinkedHashMap<String, Object>
    }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("$field must not be blank")
        }
        value
    }
}
