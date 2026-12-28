// SPDX-License-Identifier: Apache-2.0
package io.schelm.gradle;

import org.gradle.api.artifacts.Configuration;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.MapProperty;
import org.gradle.api.provider.Property;
import java.util.ArrayList;
import java.util.List;

/** Authoring inputs; the fixed product descriptor remains owned by the runtime Schema. */
public abstract class SchelmPackageExtension {
    private final List<Configuration> contractClasspaths = new ArrayList<>();

    public abstract Property<Boolean> getOwnTargetLibrary();
    public abstract Property<String> getPackageVersion();
    public abstract Property<String> getArtifactId();
    public abstract Property<String> getGroupId();
    public abstract MapProperty<String, Object> getDescriptor();
    public abstract DirectoryProperty getRenderDirectory();
    public abstract RegularFileProperty getLicenseFile();
    public abstract MapProperty<String, Object> getContractRequirements();
    public abstract MapProperty<String, Object> getContractExports();

    /** The actual compileClasspath configurations of the Application consumers of shared contracts. */
    public void contractCompileClasspath(Configuration classpath) { contractClasspaths.add(classpath); }

    List<Configuration> contractClasspaths() { return List.copyOf(contractClasspaths); }
}
