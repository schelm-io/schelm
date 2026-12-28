// SPDX-License-Identifier: Apache-2.0
package io.schelm.ops

import io.schelm.api.Environment
import io.schelm.api.KafkaFacts
import io.schelm.api.PostgresFacts
import io.schelm.api.PlatformFacts
import com.blackbuild.klum.ast.DSL

/**
 * Operations-owned Environment contract shared by applications on the
 * reference platform.
 *
 * <p>The type contains platform Facts that exist independently of one
 * application. A deployment selects these through its own binding policy.</p>
 */
@DSL
class OpsEnvironment extends Environment {
    /** Known Kafka service facts available in this context. */
    KafkaFacts messaging

    /** Known PostgreSQL service facts, currently excluding credentials. */
    PostgresFacts database

    PostgresFacts auditDatabase

    PlatformFacts platform

    /** Known network and DNS facts used when resolving logical endpoints. */
    NetworkFacts network

    /** Known Vault service facts, excluding secret values and application bindings. */
    VaultFacts vault
}
