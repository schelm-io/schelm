// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli;

import io.schelm.cli.invocation.OpsEditor;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;

final class OperationsEditorAssociations {
    static String format(CheckoutSelection deployment, SchemaExportService.OperationsExport export, OpsEditor editor) {
        String directory = SchemaExportService.relative(deployment, deployment.operationsSchemaDirectory());
        var mappings = new TreeMap<String, List<String>>();
        export.files().forEach((path, schema) -> {
            if (path.codePoints().anyMatch(Character::isISOControl))
                throw new WorkbenchProblem("Editor associations require paths without control characters");
            mappings.computeIfAbsent(directory + "/" + schema, unused -> new ArrayList<>()).add(path);
        });
        if (editor == OpsEditor.INTELLIJ) {
            var text = new StringBuilder("IntelliJ IDEA JSON Schema Mappings (relative to the project root)\n");
            mappings.forEach((schema, matches) -> {
                text.append("\nSchema file: ").append(schema).append('\n');
                for (var path : matches) text.append("  File: ").append(path).append('\n');
            });
            return text.toString();
        }

        // Red Hat YAML's settings globs match path suffixes. Modelines address the intended file directly.
        var text = new StringBuilder("VS Code YAML modelines (add the comment to each named file)\n");
        mappings.forEach((schema, matches) -> {
            for (var path : matches) {
                if (path.endsWith(".json")) {
                    text.append("\nJSON file (select schema manually): ").append(path)
                            .append("\nSchema file: ").append(schema).append('\n');
                    continue;
                }
                int separator = path.lastIndexOf('/');
                Path target = Path.of(schema);
                if (separator >= 0) target = Path.of(path.substring(0, separator)).relativize(target);
                String relative = target.toString().replace(java.io.File.separatorChar, '/');
                text.append("\nFile: ").append(path)
                        .append("\n# yaml-language-server: $schema=").append(relative).append('\n');
            }
        });
        return text.toString();
    }
}
