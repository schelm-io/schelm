// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderscript.fixtures

import com.blackbuild.klum.ast.Builder
import com.blackbuild.klum.ast.DSL

@DSL
class AssignmentTarget {
    @Builder.Assignment String description
    Map<String, String> stored

    @Builder.Method
    @Builder.Assignment
    void annotations(Map<String, String> value) {
        if (value == null || value.containsKey('forbidden')) {
            throw new IllegalArgumentException('Assignment fixture requires a non-null Map without forbidden keys')
        }
        setStored(value)
    }
}
