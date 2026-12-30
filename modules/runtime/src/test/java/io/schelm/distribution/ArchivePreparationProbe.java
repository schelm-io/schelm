// SPDX-License-Identifier: Apache-2.0
package io.schelm.distribution;

import java.nio.file.Path;

/** Separate small-heap process: a malformed ZIP count must fail before eager reader allocation. */
public final class ArchivePreparationProbe {
    public static void main(String[] args) {
        try {
            Path checkout = Path.of(args[0]);
            var application = new PackageResolver.PackagePin(new PackageResolver.Selection("sample-app", "1.0", args[1]),
                    null, checkout.resolve("locks/test/deployments/orders.lock"), "orders", null);
            var operator = new PackageResolver.PackagePin(new PackageResolver.Selection("sample-ops", "1.0", args[2]),
                    null, checkout.resolve("locks/test/operations/platform.lock"), "platform", "default");
            PackageResolver.admit(checkout, "test", PackageResolver.LockPolicy.OPTIONAL, application, operator,
                    PackageResolver.AdmissionAction.RESOLVE, null, null);
            throw new AssertionError("Forged ZIP64 count was accepted");
        } catch (IllegalArgumentException expected) {
            String reason = args.length > 3 ? args[3] : "ZIP64/multidisk";
            if (!expected.getMessage().contains(reason)) throw expected;
            System.out.println("Rejected malformed archive before unbounded allocation");
        }
    }
}
