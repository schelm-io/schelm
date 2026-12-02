// SPDX-License-Identifier: Apache-2.0
package io.schelm.ops

import io.schelm.api.Fact
import com.blackbuild.klum.ast.DSL

/** Network and DNS facts available when logical endpoints are resolved. */
@DSL
class NetworkFacts extends Fact {
    String baseDomain
}
