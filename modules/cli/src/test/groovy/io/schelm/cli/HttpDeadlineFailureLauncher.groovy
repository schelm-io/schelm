// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli

import io.schelm.cli.invocation.ResolveHandler
import io.schelm.distribution.PackageResolver
import java.nio.file.Path
import java.time.Duration

/** Test-only short deadline at the existing runtime seam; no production CLI timeout setting. */
final class HttpDeadlineFailureLauncher {
    static void main(String[] args) {
        String application = args[0], operator = args[1]
        SchelmCli.launch(Arrays.copyOfRange(args, 2, args.length), { selected ->
            new ResolveHandler(selected, { target ->
                try {
                    admit(target.cwd().resolve(target.target()), application, operator,
                        PackageResolver.AdmissionAction.RESOLVE, Duration.ofSeconds(1))
                } catch (Exception failure) { throw new OperationFailure(OperationFailure.Stage.RESOLUTION, failure) }
                throw new AssertionError('Must stop before Model evaluation')
            })
        })
    }
    static PackageResolver.Admission admit(Path root, String application, String operator,
                                            PackageResolver.AdmissionAction action, Duration deadline = Duration.ofSeconds(60)) {
        def appPin = application == null ? null : new PackageResolver.PackagePin(
            new PackageResolver.Selection('app', '1', application), null,
            root.resolve('locks/test/deployments/orders.lock'), 'orders', null)
        def opsPin = new PackageResolver.PackagePin(new PackageResolver.Selection('ops', '1', operator), null,
            root.resolve('locks/test/operations/platform.lock'), 'platform', 'default')
        PackageResolver.admit(root, 'test', PackageResolver.LockPolicy.REQUIRED, appPin, opsPin,
            action, null, { } as PackageResolver.BeforeLockWrite, deadline)
    }

}
