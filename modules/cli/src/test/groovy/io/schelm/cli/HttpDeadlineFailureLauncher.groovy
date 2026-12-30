// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli

import io.schelm.cli.invocation.ResolveHandler
import io.schelm.distribution.PackageResolver
import java.time.Duration

/** Test-only short deadline at the existing runtime seam; no production CLI timeout setting. */
final class HttpDeadlineFailureLauncher {
    static void main(String[] args) {
        String application = args[0], operator = args[1]
        SchelmCli.launch(Arrays.copyOfRange(args, 2, args.length), { selected ->
            new ResolveHandler(selected, { target ->
                try {
                    PackageResolver.locked(target.cwd().resolve(target.target()), null,
                            new PackageResolver.Selection('app', '1', application),
                            new PackageResolver.Selection('ops', '1', operator), Duration.ofSeconds(1))
                } catch (Exception failure) { throw new OperationFailure(OperationFailure.Stage.RESOLUTION, failure) }
                throw new AssertionError('Must stop before Model evaluation')
            })
        })
    }
}
