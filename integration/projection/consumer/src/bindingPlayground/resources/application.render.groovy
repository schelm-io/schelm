// SPDX-License-Identifier: Apache-2.0
import bindingplayground.SupplierPlan
import io.schelm.renderexec.RunKey

Set<RunKey<?>> requires() {
    events << 'application:requires'
    [SupplierPlan.VIEW] as Set
}

events << 'application:body'
observed << shared.require(SupplierPlan.VIEW)
