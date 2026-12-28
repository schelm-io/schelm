// SPDX-License-Identifier: Apache-2.0
package io.schelm.demo

/** Callable rendering using the original scripts of the published reference products. */
final class RenderApplications {
    private RenderApplications() {}

    static void main(String[] args) {
        if (args.length != 2 || !(args[0] in ['order', 'worker']))
            throw new IllegalArgumentException('Usage: RenderApplications <order|worker> <environment>')
        String application = args[0]
        print ReferenceInputs.rendered(application, ReferenceInputs.environment(args[1]), ReferenceInputs.application(application))
    }
}
