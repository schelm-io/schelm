// SPDX-License-Identifier: Apache-2.0
package io.schelm.ops

import io.schelm.api.Fact
import com.blackbuild.klum.ast.DSL

/**
 * Facts known about an external Vault installation and its environment root.
 * ScHelm models references and bindings but never stores secret values here.
 */
@DSL
class VaultFacts extends Fact {
    String address
    String root
}
