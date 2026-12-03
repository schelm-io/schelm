// SPDX-License-Identifier: Apache-2.0
package io.schelm.demo

import io.schelm.api.Environment
import io.schelm.api.EnvironmentProvider
import io.schelm.api.Application
import io.schelm.environment.OrderEnvironment
import io.schelm.environment.OrderEnvironments
import io.schelm.worker.WorkerEnvironments

/** Executable file-input tracer using the selected Schema Package descriptors. */
final class RenderApplications {
    private RenderApplications() {}

    static void main(String[] args) {
        if (args.length < 2) {
            throw new IllegalArgumentException(
                'Usage: RenderApplications <order|worker> <environment>'
            )
        }

        String applicationName = args[0]
        switch (applicationName) {
            case 'order':
                renderOrder(args)
                return
            case 'worker':
                renderWorker(args)
                return
            default:
                throw new IllegalArgumentException(
                    "Unknown Application '$applicationName'. Available: order, worker"
                )
        }
    }

    private static void renderOrder(String[] args) {
        if (args.length != 2) throw new IllegalArgumentException('Order usage: RenderApplications order <environment>')
        EnvironmentProvider shared = ReferenceInputs.sharedEnvironments()
        OrderEnvironments inputs = ReferenceInputs.orderEnvironments(shared)
        Application application = ReferenceInputs.application('order', select(args[1], inputs.environments))
        print ReferenceInputs.rendered('order', application)
    }

    private static void renderWorker(String[] args) {
        if (args.length != 2) {
            throw new IllegalArgumentException(
                'Worker usage: RenderApplications worker <environment>'
            )
        }
        EnvironmentProvider shared = ReferenceInputs.sharedEnvironments()
        WorkerEnvironments inputs = ReferenceInputs.workerEnvironments(shared)
        Application application = ReferenceInputs.application('worker', select(args[1], inputs.environments))
        print ReferenceInputs.rendered('worker', application)
    }

    private static Environment select(String name, Map<String, ? extends Environment> environments) {
        Environment selected = environments[name]
        if (selected == null) {
            throw new IllegalArgumentException(
                "Unknown Environment '$name'. Available: " + environments.keySet().sort().join(', ')
            )
        }
        selected
    }
}
