// SPDX-License-Identifier: Apache-2.0
package io.schelm.gradle;

import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.MapProperty;
import org.gradle.api.provider.Property;

/** Authoring inputs; the fixed product descriptor remains owned by the runtime Schema. */
public abstract class SchelmPackageExtension {
    public abstract Property<Boolean> getOwnTargetLibrary();
    public abstract Property<String> getPackageVersion();
    public abstract Property<String> getArtifactId();
    public abstract Property<String> getGroupId();
    public abstract MapProperty<String, Object> getDescriptor();
    public abstract DirectoryProperty getRenderDirectory();
    public abstract RegularFileProperty getLicenseFile();
}
