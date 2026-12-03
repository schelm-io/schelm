// SPDX-License-Identifier: Apache-2.0
package io.schelm.distribution;

import java.nio.file.Path;

/** Separate small-heap process: a malformed ZIP count must fail before eager reader allocation. */
public final class ArchivePreparationProbe {
    public static void main(String[] args) {
        try {
            PackageResolver.resolve(Path.of(args[0]), null,
                    new PackageResolver.Selection("sample-app", "1.0", args[1]),
                    new PackageResolver.Selection("sample-ops", "1.0", args[2]));
            throw new AssertionError("Forged ZIP64 count was accepted");
        } catch (IllegalArgumentException expected) {
            String reason = args.length > 3 ? args[3] : "ZIP64/multidisk";
            if (!expected.getMessage().contains(reason)) throw expected;
            System.out.println("Rejected malformed archive before unbounded allocation");
        }
    }
}
