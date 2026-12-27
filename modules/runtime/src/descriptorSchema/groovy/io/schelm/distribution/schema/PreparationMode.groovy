// SPDX-License-Identifier: Apache-2.0
package io.schelm.distribution.schema

import com.blackbuild.klum.ast.Struct
import com.fasterxml.jackson.annotation.JsonProperty

enum PreparationMode {
    @Struct.Name('trivial') @JsonProperty('trivial') TRIVIAL,
    @Struct.Name('joint') @JsonProperty('joint') JOINT
}
