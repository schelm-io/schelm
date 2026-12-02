// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderplan;

import java.nio.file.Path;
import java.util.Objects;

/** Caller-named local directory. The planner resolves its real directory before selection. */
public record InputRoot(String id, Path directory) {
    public InputRoot {
        if (id == null || id.isBlank()) throw new IllegalArgumentException("Input root needs a nonblank id");
        directory = Objects.requireNonNull(directory, "directory").toAbsolutePath().normalize();
    }
}
