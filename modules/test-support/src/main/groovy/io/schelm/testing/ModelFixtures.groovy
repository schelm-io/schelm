// SPDX-License-Identifier: Apache-2.0
package io.schelm.testing

import io.schelm.api.ModelFileLoader
import java.nio.charset.StandardCharsets

/** Thin routes to the production loader. Authors own Models, keys and selected context. */
final class ModelFixtures {
    private ModelFixtures() {}

    static <T> T yamlResource(Class<T> schema, ClassLoader loader, String resource, String key,
                               Map<String, ?> context = [:], Closure<?> overrides = null) {
        URL source = loader.getResource(resource)
        if (source == null) throw new IllegalArgumentException("Missing YAML Model resource: $resource")
        String text
        try {
            new InputStreamReader(source.openStream(), StandardCharsets.UTF_8.newDecoder()).withCloseable { reader ->
                text = reader.text
            }
        } catch (IOException failure) {
            throw new IllegalArgumentException("Cannot read UTF-8 YAML Model resource: ${source.toExternalForm()}", failure)
        }
        ModelFileLoader.loadYaml(schema, text, source.toExternalForm(), key, context, overrides)
    }
}
