// SPDX-License-Identifier: Apache-2.0
package io.schelm.worker

import io.schelm.api.PackageMetadata

/** Application identity for callable examples. */
final class WorkerPackage {
    static final PackageMetadata METADATA = new PackageMetadata('order-worker', [
        application: WorkerApplication.name
    ])

    private WorkerPackage() {}
}
