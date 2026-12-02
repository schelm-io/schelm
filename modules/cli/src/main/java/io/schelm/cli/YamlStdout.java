// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli;

import io.schelm.artifact.*;
import java.util.List;

/** The executable's explicit one-artifact YAML stdout boundary. */
public final class YamlStdout {
    private YamlStdout() {}
    public static String content(ArtifactSnapshot snapshot) {
        ArtifactChecks.check(snapshot, List.of()).requireValid();
        if (snapshot.artifacts().size() != 1)
            throw new IllegalArgumentException("CLI stdout requires exactly one YAML artifact; got " + snapshot.artifacts().size());
        Artifact artifact = snapshot.artifacts().getFirst();
        if (!artifact.mediaType().equalsIgnoreCase("application/yaml"))
            throw new IllegalArgumentException("CLI stdout requires application/yaml; got " + artifact.mediaType());
        return artifact.content();
    }
}
