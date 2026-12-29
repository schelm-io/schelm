// SPDX-License-Identifier: Apache-2.0
import bindingplayground.Endpoint
import bindingplayground.PlaygroundModel
import bindingplayground.SupplierFactory
import bindingplayground.SupplierView
import io.schelm.binding.Provides
import io.schelm.binding.Requires

events << 'supplier:body'
@Requires Endpoint primary
@Requires('playground/fallback') Endpoint fallback
@Provides('playground/supplier-view') SupplierView view = SupplierFactory.create((PlaygroundModel) model, primary, fallback)
