// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli

import java.nio.file.Files
import java.nio.file.Path

/** Independent copies of files produced by prepareGitOpsFixtures for this CLI and Package build. */
final class ResolvedFixture {
    static void copyConfig(Path source, Path checkout) {
        ['schelm-repo.yaml', 'schelm.yaml', 'ops.schelm.yaml'].each { name ->
            Files.copy(source.resolve(name), checkout.resolve(name))
        }
    }

    static void copyState(Path source, Path checkout) {
        copyPins(source, checkout)
        copyTree(source.resolve('.schelm'), checkout.resolve('.schelm'))
    }

    static void copyPins(Path source, Path checkout) {
        copyTree(source.resolve('locks'), checkout.resolve('locks'))
    }

    static void copyTree(Path source, Path target) {
        Files.walk(source).withCloseable { paths ->
            paths.forEach { path ->
                Path destination = target.resolve(source.relativize(path))
                if (Files.isDirectory(path)) Files.createDirectories(destination)
                else Files.copy(path, destination)
            }
        }
    }

    private ResolvedFixture() {}
}
