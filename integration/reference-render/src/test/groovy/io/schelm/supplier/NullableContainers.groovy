// SPDX-License-Identifier: Apache-2.0
package io.schelm.supplier

import com.blackbuild.klum.ast.DSL

/** Neutral research fixture: no ScHelm inputs or copy customization. */
@DSL
class NullableContainers {
    Map<String, String> entries = null
    List<String> values = null
}
