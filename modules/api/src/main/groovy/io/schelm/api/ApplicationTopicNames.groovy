// SPDX-License-Identifier: Apache-2.0
package io.schelm.api

import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Key
import com.blackbuild.klum.ast.Validate

/** Operations-owned names for one exact Application Package identity. */
@DSL
class ApplicationTopicNames {
    @Key String applicationId
    Map<String, String> names

    @Validate void validNames() {
        assert applicationId != null && !applicationId.isBlank() && applicationId == applicationId.trim(): 'Expected nonblank application ID without surrounding whitespace'
        assert !names.isEmpty(): 'Application topic names must not be empty'
        requireNames(names)
    }

    static void requireNames(Map<String, String> names) {
        assert names.every { key, value -> key != null && !key.isBlank() && value != null && !value.isBlank() }:
            'Explicit topic keys and names must not be blank'
    }
}
