// SPDX-License-Identifier: Apache-2.0
import bindingplayground.SupplierInputs
import bindingplayground.SupplierPlan
import bindingplayground.SupplierView
import groovy.transform.CompileStatic
import io.schelm.renderexec.RunKey

Set<RunKey<?>> provides() {
    events << 'supplier:provides'
    [SupplierPlan.VIEW] as Set
}

Set<RunKey<?>> requires() {
    events << 'supplier:requires'
    SupplierPlan.requires()
}

@CompileStatic
SupplierView project(SupplierInputs inputs) {
    new SupplierView(inputs.model(), inputs.primary(), inputs.fallback())
}

events << 'supplier:body'
shared.value(SupplierPlan.VIEW, project(SupplierPlan.resolve(binding, shared)))
