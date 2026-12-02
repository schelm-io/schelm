// SPDX-License-Identifier: Apache-2.0
package io.schelm.artifact;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/** Test-only bridge to the runtime's package-private directory-rename fault seam. */
public final class FailingDirectoryPublisher {
    public static ArtifactPublisher open(Path directory, int failingStep) throws IOException {
        int[] moves = {0};
        return new ArtifactPublisher(directory, (source, target) -> {
            if (++moves[0] == failingStep) throw new IOException("SECRET_PUBLICATION_SENTINEL injected rename step " + failingStep);
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE);
        });
    }
}
