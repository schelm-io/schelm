// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderer

import groovy.transform.CompileStatic

/** One resolved Strimzi simple-authorization ACL entry. */
@CompileStatic
final class StrimziKafkaAcl {
    final String resourceType
    final String resourceName
    final String patternType
    final List<String> operations
    final String host

    StrimziKafkaAcl(
        String resourceType,
        String resourceName,
        Collection<String> operations,
        String patternType = 'literal',
        String host = '*'
    ) {
        this.resourceType = requireText(resourceType, 'resourceType')
        this.resourceName = requireText(resourceName, 'resourceName')
        this.patternType = requireText(patternType, 'patternType')
        if (operations == null || operations.isEmpty()) {
            throw new IllegalArgumentException('operations must not be empty')
        }
        this.operations = Collections.unmodifiableList(new ArrayList<>(operations))
        this.host = requireText(host, 'host')
    }

    Map<String, Object> asDocument() {
        [
            resource: [
                type: resourceType,
                name: resourceName,
                patternType: patternType
            ],
            operations: operations,
            host: host
        ] as LinkedHashMap<String, Object>
    }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("$field must not be blank")
        }
        value
    }
}
