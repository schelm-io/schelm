// SPDX-License-Identifier: Apache-2.0
package io.schelm.distribution.schema

import com.blackbuild.klum.ast.Struct
import com.fasterxml.jackson.annotation.JsonProperty

/** Closed product roles with exact external tokens shared by FromStruct and JSON Schema. */
enum PackageKind {
    @Struct.Name('application') @JsonProperty('application') APPLICATION,
    @Struct.Name('operations') @JsonProperty('operations') OPERATIONS
}
