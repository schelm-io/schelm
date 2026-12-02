// SPDX-License-Identifier: Apache-2.0
package io.schelm.distribution.schema

import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Required
import com.blackbuild.klum.ast.Struct
import com.blackbuild.klum.ast.Validate
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size

/** Both identity fields are mandatory; membership is validated against the selected Operator. */
@DSL
class OperatorRequirement {
    /** Expected Operator ID. */
    @Required @Struct.Required @Pattern(regexp = '\\S(?:[\\s\\S]*\\S)?') String id
    /** Expected Operator version. */
    @Required @Struct.Required @Pattern(regexp = '\\S(?:[\\s\\S]*\\S)?') String version
    @Validate
    void intrinsicContract() {
        assert !id.isBlank() && id == id.trim(): 'Invalid provided Operator id'
        assert !version.isBlank() && version == version.trim(): 'Invalid provided Operator version'
    }
}
