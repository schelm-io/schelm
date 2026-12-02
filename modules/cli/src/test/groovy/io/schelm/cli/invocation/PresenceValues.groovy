// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli.invocation

import com.blackbuild.klum.ast.DSL

// Mapping controls only: these are NOT new product options or a deployment override language.
@DSL
class PresenceValues {
    boolean enabled = true
    int count = 7
    String text = 'fallback'
    List<String> values
}
