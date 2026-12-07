// SPDX-License-Identifier: Apache-2.0
import bindingplayground.SupplierFactory
import bindingplayground.SupplierPlan
import io.schelm.renderexec.RunKey

Set<RunKey<?>> provides() {
    events << 'supplier:provides'
    [SupplierPlan.VIEW] as Set
}

Set<RunKey<?>> requires() {
    events << 'supplier:requires'
    SupplierPlan.requires()
}

events << 'supplier:body'
shared.value(SupplierPlan.VIEW, SupplierFactory.create(binding, shared))
