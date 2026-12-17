// SPDX-License-Identifier: Apache-2.0
package io.schelm.gradle;

import groovy.json.JsonOutput;
import org.gradle.api.DefaultTask;
import org.gradle.api.GradleException;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.tasks.*;
import org.gradle.work.DisableCachingByDefault;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.TreeMap;

/** Shares the selected original artifacts' roots between Package assembly and editor metadata. */
@DisableCachingByDefault(because = "Artifact scanning is local work")
public abstract class ScanTargetLibraries extends DefaultTask {
    @InputFiles @PathSensitive(PathSensitivity.NAME_ONLY)
    public abstract ConfigurableFileCollection getArtifacts();
    @OutputFile public abstract RegularFileProperty getDeclarations();

    @TaskAction public void scan() throws IOException {
        var groups = new ArrayList<Map<String, Object>>();
        var owners = new TreeMap<String, String>();
        var budget = new TargetArtifactRoots.Budget();
        for (File jar : getArtifacts().getFiles().stream().sorted(Comparator.comparing(File::getName)).toList()) {
            var types = TargetArtifactRoots.read(jar, budget);
            if (types.isEmpty()) continue;
            String member = "lib/" + jar.getName();
            for (String type : types) {
                String previous = owners.putIfAbsent(type, member);
                if (previous != null)
                    throw new GradleException("Duplicate target class " + type + " in " + previous + " and " + member);
            }
            var group = new LinkedHashMap<String, Object>();
            group.put("jar", member);
            group.put("types", types);
            groups.add(group);
        }
        var output = getDeclarations().get().getAsFile().toPath();
        Files.createDirectories(output.getParent());
        Files.writeString(output, JsonOutput.toJson(groups) + "\n");
    }
}
