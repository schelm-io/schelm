// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderscript.fixtures

import com.blackbuild.klum.ast.*

@DSL
class Acl {
    @Required String resource
    List<String> operations
}
