// SPDX-License-Identifier: Apache-2.0
package io.schelm.api;

import java.util.Map;

/** Trusted Schema-owned collection of completed named Environments. */
public interface EnvironmentDefinition {
    Map<String, ? extends Environment> getEnvironments();
}
