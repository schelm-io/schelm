// SPDX-License-Identifier: Apache-2.0
import bindingplayground.SupplierFactory
import bindingplayground.SupplierPlan
import io.schelm.renderexec.RunKey

Set<RunKey<?>> requires() {
    events << 'local:requires'
    SupplierPlan.requires()
}

events << 'local:body'
observed << SupplierFactory.create(binding, shared)
