// SPDX-License-Identifier: Apache-2.0
package io.schelm.worker

import io.schelm.api.PackageMetadata

/** Static Package entry point until descriptor loading is implemented. */
final class WorkerPackage {
    static final PackageMetadata METADATA = new PackageMetadata('order-worker', [
        application: WorkerApplication.name,
        environment: WorkerEnvironments.name
    ])

    private WorkerPackage() {}
}
