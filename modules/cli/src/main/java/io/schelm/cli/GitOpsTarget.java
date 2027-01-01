// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli;

import io.schelm.cli.invocation.CheckoutOperation;
import java.nio.file.Path;
import java.util.Objects;

/** GitOps selection inputs. Relative arguments use the caller's working directory. */
public record GitOpsTarget(Path cwd, String checkout, String target, String deployment, String operations, String release,
                           String stage) {
    public GitOpsTarget {
        cwd = Objects.requireNonNull(cwd, "cwd").toAbsolutePath().normalize();
    }

    public static GitOpsTarget from(CheckoutOperation request) {
        return new GitOpsTarget(Path.of("").toAbsolutePath(), request.getCheckout(), request.getTarget(),
                request.getDeployment(), request.getOperations(), request.getRelease(), request.getEnvironment());
    }
}
