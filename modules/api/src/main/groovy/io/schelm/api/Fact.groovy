// SPDX-License-Identifier: Apache-2.0
package io.schelm.api

import com.blackbuild.klum.ast.DSL

/**
 * Operator-supplied information that gives an application Domain concrete
 * meaning in one Environment.
 *
 * <p>A Fact is not owned by an application Domain. Domains link to the exact
 * Fact instance selected from their bound Environment.</p>
 */
@DSL
abstract class Fact {}

/** Base type for facts shared by messaging technologies. */
@DSL
abstract class MessagingFacts extends Fact {}

/** Base type for facts shared by database technologies. */
@DSL
abstract class DatabaseFacts extends Fact {}
