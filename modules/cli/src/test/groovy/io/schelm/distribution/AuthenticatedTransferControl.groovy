// SPDX-License-Identifier: Apache-2.0
package io.schelm.distribution

import java.nio.file.Path
import java.time.Duration

/** Package-private transport seam, exposed to focused CLI tests only. */
final class AuthenticatedTransferControl {
    static void download(URI source, Path destination, Duration deadline, RepositoryAuthentication binding) {
        PackageResolver.download(source, destination, deadline, binding)
    }
}
