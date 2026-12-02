// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderscript.fixtures

import com.blackbuild.klum.ast.*

/** Small test Schema only; not the generated Kubernetes/Strimzi target library. */
@DSL
class KafkaUser {
    @Required String name
    List<Acl> acls
}
