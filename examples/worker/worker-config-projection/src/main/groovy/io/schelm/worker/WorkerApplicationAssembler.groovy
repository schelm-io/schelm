// SPDX-License-Identifier: Apache-2.0
package io.schelm.worker

import io.schelm.api.Environment
import io.schelm.api.ModelFileLoader
import io.schelm.ops.OpsEnvironment
import com.blackbuild.klum.ast.DelegatesToBuilder

/** Application-owned materialization entry point for the Worker. */
final class WorkerApplicationAssembler {
    private WorkerApplicationAssembler() {}

    static WorkerApplication materialize(
        Environment selectedEnvironment,
        File recipe,
        @DelegatesToBuilder(WorkerApplication) Closure<?> applicationInput = {}
    ) {
        if (!(selectedEnvironment instanceof OpsEnvironment)) {
            String actualType = selectedEnvironment?.class?.name ?: 'null'
            throw new IllegalArgumentException(
                "Worker requires an OpsEnvironment but received $actualType"
            )
        }

        ModelFileLoader.load(WorkerApplication, recipe,
            [environment: selectedEnvironment], applicationInput)
    }
}
