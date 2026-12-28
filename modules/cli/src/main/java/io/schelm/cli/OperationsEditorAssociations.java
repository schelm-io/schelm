// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli;

import io.schelm.cli.invocation.OpsEditor;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;

final class OperationsEditorAssociations {
    private record Match(String path, boolean pattern) {}

    static String format(CheckoutDeployment deployment, SchemaExportService.OperationsExport export, OpsEditor editor) {
        String directory = SchemaExportService.relative(deployment, deployment.operationsSchemaDirectory());
        var mappings = new TreeMap<String, List<Match>>();
        export.files().forEach((path, schema) -> {
            if (path.codePoints().anyMatch(Character::isISOControl))
                throw new WorkbenchProblem("Editor associations require paths without control characters");
            mappings.computeIfAbsent(directory + "/" + schema, unused -> new ArrayList<>()).add(new Match(path, false));
        });
        export.patterns().forEach((pattern, schema) -> {
            // The one convention path is emitted by the Operations plan; explicit fragments must not
            // receive a second conflicting schema through this pattern.
            if (export.files().entrySet().stream().anyMatch(file ->
                    file.getKey().matches("environments/[^/]+\\.yaml") && !file.getValue().equals(schema)))
                throw new WorkbenchProblem("An explicit file conflicts with the conventional Environment editor pattern");
            mappings.computeIfAbsent(directory + "/" + schema, unused -> new ArrayList<>()).add(new Match(pattern, true));
        });

        if (editor == OpsEditor.INTELLIJ) {
            var text = new StringBuilder("IntelliJ IDEA JSON Schema Mappings (relative to the project root)\n");
            mappings.forEach((schema, matches) -> {
                text.append("\nSchema file: ").append(schema).append('\n');
                for (var match : matches)
                    text.append(match.pattern() ? "  File path pattern: " : "  File: ").append(match.path()).append('\n');
            });
            return text.toString();
        }

        // Red Hat YAML's settings globs match path suffixes. Modelines address the intended file directly.
        var text = new StringBuilder("VS Code YAML modelines (add the comment to each named file)\n");
        mappings.forEach((schema, matches) -> {
            for (var match : matches) {
                if (match.path().endsWith(".json")) {
                    text.append("\nJSON file (select schema manually): ").append(match.path())
                            .append("\nSchema file: ").append(schema).append('\n');
                    continue;
                }
                int separator = match.path().lastIndexOf('/');
                Path target = Path.of(schema);
                // Parse only directory names, even when the last segment is a convention glob.
                if (separator >= 0) target = Path.of(match.path().substring(0, separator)).relativize(target);
                String relative = target.toString().replace(java.io.File.separatorChar, '/');
                text.append(match.pattern() ? "\nFiles matching at the checkout root: " : "\nFile: ").append(match.path())
                        .append("\n# yaml-language-server: $schema=").append(relative).append('\n');
            }
        });
        return text.toString();
    }
}
