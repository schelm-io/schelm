// SPDX-License-Identifier: Apache-2.0
package io.schelm.runtime

import io.schelm.distribution.PreparedProduct

import java.nio.file.Path

/** Assesses the declared scope of one selected Application and Operations stage. */
final class OperationsInspection {
    private OperationsInspection() {}

    /**
     * The caller supplies verified Products and the selected checkout files.
     * A null assignment source denotes a selection without an assignment document.
     */
    static PreparationCompleteness.Report inspect(PreparedProduct application, PreparedProduct operator,
            OperationsSources sources, File assignmentSource, File applicationSource, Path checkout,
            Map<String, String> inputSelections, String stage, ScopedApplication scoped = null) {
        ModelInvocation.withPackages(application, operator, scoped) { invocation ->
            def loader = invocation.loader
            def plan = PreparationCompleteness.admit(application, operator, loader)
            def operations = OperationsModels.admit(operator, loader, sources)
            def inputs = DeclaredInputs.admit(application, plan.applicationType(), loader)
            def scopedAdmission = invocation.admitScopedApplication(plan.applicationType(), scoped, inputs)
            def scopedConstruction = invocation.prepareScopedApplication(scopedAdmission)

            def context = invocation.completeInputs(inputs, checkout, inputSelections)
            def inventory = operations.inspectSelectedInventory(sources, checkout, stage, invocation)
            def assignments = invocation.completeAssignments(assignmentSource, application.descriptor().id())
            def completed = invocation.completeApplication(plan.applicationType(), applicationSource, context, scopedConstruction)
            def assignmentOrigin = assignmentSource == null ? null : OperationsModels.origin(checkout, assignmentSource)
            plan.inspect(stage, completed, inventory, assignments, assignmentOrigin)
        }
    }
}
