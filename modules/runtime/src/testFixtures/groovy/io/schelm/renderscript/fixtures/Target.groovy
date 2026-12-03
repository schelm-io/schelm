// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderscript.fixtures

import com.blackbuild.klum.ast.*

@DSL
class Target {
    @Required String value
    Child child
    String derived
    @PostCreate void created() { Trace.events << 'create' }
    @PostApply void applied() { derived = value?.toUpperCase(); Trace.events << "apply:$value".toString() }
}
