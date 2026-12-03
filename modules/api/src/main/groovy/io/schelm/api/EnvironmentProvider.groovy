// SPDX-License-Identifier: Apache-2.0
package io.schelm.api

import com.blackbuild.klum.ast.DSL

/**
 * Base contract for constructing, validating, and selecting named
 * Environments.
 *
 * <p>A provider is an operator-facing construction tool rather than the
 * deployment context passed to an Application. It owns the available base
 * Environments and may later add lifecycle, validation, layering, and
 * selection behavior. Applications receive only one selected Environment or
 * an application-specific Environment composed from that selection.</p>
 */
@DSL
class EnvironmentProvider implements EnvironmentDefinition {
    /** Named operator contexts available for selection and composition. */
    Map<String, Environment> environments
}
