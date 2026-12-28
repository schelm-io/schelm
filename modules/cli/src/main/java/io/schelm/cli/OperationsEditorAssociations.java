// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli;

import com.fasterxml.jackson.core.JsonFactory;
import io.schelm.cli.invocation.OpsEditor;

import java.io.IOException;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;

final class OperationsEditorAssociations {
    private record Match(String path, boolean pattern) {}

    static String format(CheckoutDeployment deployment, SchemaExportService.OperationsExport export, OpsEditor editor)
            throws IOException {
        String directory = SchemaExportService.relative(deployment, deployment.operationsSchemaDirectory());
        var mappings = new TreeMap<String, List<Match>>();
        export.files().forEach((path, schema) -> {
            // VS Code interprets literal paths as globs. Keep the same honest match in both editors.
            if (path.matches(".*[!*?{}\\[\\]\\\\].*") || path.codePoints().anyMatch(Character::isISOControl))
                throw new WorkbenchProblem("Editor associations require paths without glob or control characters");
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

        var text = new StringWriter();
        try (var json = new JsonFactory().createGenerator(text)) {
            json.useDefaultPrettyPrinter();
            json.writeStartObject();
            json.writeObjectFieldStart("yaml.schemas");
            for (var mapping : mappings.entrySet()) {
                json.writeArrayFieldStart("./" + mapping.getKey());
                for (var match : mapping.getValue()) json.writeString("/" + match.path());
                json.writeEndArray();
            }
            json.writeEndObject();
            json.writeEndObject();
        }
        return text + "\n";
    }
}
