// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli

import java.nio.file.Files
import java.nio.file.Path

/** Every failure case owns a private copy of an actual successful directory publication. */
final class PreviousPublication {
    private byte[] contents

    synchronized void prepare(Path destination, Closure publish) {
        if (contents == null) {
            publish.call()
            contents = Files.readAllBytes(destination)
        } else {
            Files.createDirectories(destination.parent)
            Files.write(destination, contents)
        }
    }
}
