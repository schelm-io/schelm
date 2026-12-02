// SPDX-License-Identifier: Apache-2.0
package io.schelm.testing

import io.schelm.artifact.Artifact
import io.schelm.artifact.ArtifactSnapshot
import org.yaml.snakeyaml.LoaderOptions
import org.yaml.snakeyaml.Yaml
import org.yaml.snakeyaml.constructor.SafeConstructor

/** Structural access only. Snapshots/artifacts/raw YAML remain the authoritative outputs. */
final class YamlDocuments {
    private YamlDocuments() {}

    static Artifact artifact(ArtifactSnapshot snapshot, String path) {
        def matches = snapshot.artifacts().findAll { it.path() == path }
        if (matches.size() != 1)
            throw new IllegalArgumentException("Expected one artifact '$path', found ${matches.size()}")
        Artifact result = matches[0]
        requireYaml(result)
        result
    }

    static List<Map> documents(Artifact artifact) {
        requireYaml(artifact)
        def options = new LoaderOptions()
        options.allowDuplicateKeys = false
        new Yaml(new SafeConstructor(options)).loadAll(artifact.content()).collect { value ->
            if (!(value instanceof Map))
                throw new IllegalArgumentException("Expected mapping document in '${artifact.path()}'")
            value as Map
        }
    }

    private static void requireYaml(Artifact artifact) {
        if (artifact.mediaType() != 'application/yaml')
            throw new IllegalArgumentException("Expected application/yaml for '${artifact.path()}', found ${artifact.mediaType()}")
    }

    static Map resource(List<Map> documents, String apiVersion, String kind, String name, String namespace = null) {
        def matches = documents.findAll {
            it.apiVersion == apiVersion && it.kind == kind && it.metadata instanceof Map &&
                it.metadata.name == name && it.metadata.namespace == namespace
        }
        if (matches.size() != 1)
            throw new IllegalArgumentException("Expected one $apiVersion/$kind/$namespace/$name, found ${matches.size()}")
        matches[0]
    }
}
