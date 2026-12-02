// SPDX-License-Identifier: Apache-2.0
package io.schelm.gradle;

import org.gradle.api.provider.Property;
import org.gradle.api.provider.SetProperty;

/** Explicit test choices; no Application, Environment or assertion policy. */
public abstract class SchelmAuthorTestingExtension {
    public abstract SetProperty<String> getDslSourceSets();
    public abstract Property<Boolean> getTestSupport();
}
