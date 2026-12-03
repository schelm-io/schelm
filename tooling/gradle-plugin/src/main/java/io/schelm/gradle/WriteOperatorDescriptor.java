// SPDX-License-Identifier: Apache-2.0
package io.schelm.gradle;

import org.gradle.api.DefaultTask;
import org.gradle.api.GradleException;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.FileSystemOperations;
import org.gradle.api.provider.MapProperty;
import org.gradle.api.tasks.*;
import org.gradle.work.DisableCachingByDefault;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import javax.inject.Inject;

/** Generates only the existing thin Operator compile descriptor for this project's own owner JAR. */
@DisableCachingByDefault(because = "Small local authoring resource; no remote build-cache contract")
public abstract class WriteOperatorDescriptor extends DefaultTask {
    @Input public abstract MapProperty<String, String> getFields();
    @OutputDirectory public abstract DirectoryProperty getOutputDirectory();
    @Inject protected abstract FileSystemOperations getFileSystemOperations();

    @TaskAction public void write() throws Exception {
        var directory = getOutputDirectory().get().getAsFile().toPath();
        getFileSystemOperations().delete(spec -> spec.delete(directory));
        Files.createDirectories(directory);
        var output = directory.resolve("META-INF/schelm/package.properties");
        Map<String, String> fields = getFields().get();
        if (fields.isEmpty()) return;
        Files.createDirectories(output.getParent());
        StringBuilder text = new StringBuilder();
        for (String key : List.of("id", "version", "environmentType")) {
            String value = fields.get(key);
            if (value == null || value.isBlank()) throw new GradleException("Operator descriptor needs " + key);
            // A deterministic ordinary Properties resource, with no timestamp header.
            text.append(key).append('=').append(escape(value)).append('\n');
        }
        Files.writeString(output, text, StandardCharsets.UTF_8);
    }

    private static String escape(String value) {
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '\\') result.append("\\\\");
            else if (c == '\n') result.append("\\n");
            else if (c == '\r') result.append("\\r");
            else if (c == '\t') result.append("\\t");
            else if (c == '\f') result.append("\\f");
            else if (i == 0 && c == ' ') result.append("\\ ");
            else result.append(c);
        }
        return result.toString();
    }
}
