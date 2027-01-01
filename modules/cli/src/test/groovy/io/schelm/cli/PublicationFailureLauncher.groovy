// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli

import io.schelm.artifact.FailingDirectoryPublisher
import io.schelm.cli.invocation.RenderHandler

/** Test-only rename fault at the real process host/handler/service boundary; never packaged. */
final class PublicationFailureLauncher {
    static void main(String[] args) {
        int step = Integer.parseInt(args[0])
        SchelmCli.launch(Arrays.copyOfRange(args, 1, args.length), { selected ->
            new RenderHandler(selected, GitOpsRenderer::renderTo,
                    new RenderOutputPolicy({ path ->
                        def publisher = FailingDirectoryPublisher.open(path, step)
                        if (step == 0) Thread.currentThread().interrupt()
                        publisher
                    }))
        })
    }
}
