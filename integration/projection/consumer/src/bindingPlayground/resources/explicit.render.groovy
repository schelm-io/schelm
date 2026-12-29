// SPDX-License-Identifier: Apache-2.0
import bindingplayground.Endpoint
import bindingplayground.PlaygroundModel
import bindingplayground.SupplierInputs
import bindingplayground.SupplierView
import groovy.transform.CompileStatic
import io.schelm.binding.Provides
import io.schelm.binding.Requires

@CompileStatic
SupplierView project(SupplierInputs inputs) {
    new SupplierView(inputs.model(), inputs.primary(), inputs.fallback())
}

events << 'supplier:body'
@Requires Endpoint primary
@Requires('playground/fallback') Endpoint fallback
@Provides('playground/supplier-view') SupplierView view = project(new SupplierInputs((PlaygroundModel) model, primary, fallback))
