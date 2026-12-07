// SPDX-License-Identifier: Apache-2.0
import bindingplayground.SupplierPlan
import io.schelm.renderexec.RunKey

Set<RunKey<?>> provides() {
    events << 'facts:provides'
    [SupplierPlan.FALLBACK_ENDPOINT, SupplierPlan.DEFAULT_ENDPOINT] as Set
}

events << 'facts:body'
shared.value(SupplierPlan.FALLBACK_ENDPOINT, fallback)
shared.value(SupplierPlan.DEFAULT_ENDPOINT, primary)
