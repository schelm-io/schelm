// SPDX-License-Identifier: Apache-2.0
package io.schelm.runtime

import io.schelm.api.Application
import io.schelm.distribution.PreparedProduct

import java.nio.file.Path

/** Assesses the declared scope of one selected Application and Operations stage. */
final class OperationsInspection {
    private OperationsInspection() {}

    /** Read the shared version contract of an already admitted pair without opening a Model or data source. */
    static ManagedMember managedMember(PreparedProduct application, PreparedProduct operator) {
        ModelInvocation.withPackages(application, operator) { invocation ->
            Class<?> root = Class.forName(application.descriptor().applicationType(), false, invocation.loader)
                .asSubclass(Application)
            def inputs = DeclaredInputs.admit(application, root, invocation.loader)
            def reserved = ScopedRootCommands.read(root, inputs.scopedLinks(), true)
            ManagedMember.read(application, root, reserved)
        }
    }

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
            def scopedAdmission = invocation.admitScopedApplication(application, plan.applicationType(), scoped, inputs)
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
