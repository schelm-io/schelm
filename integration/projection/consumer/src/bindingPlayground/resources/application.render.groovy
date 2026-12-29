// SPDX-License-Identifier: Apache-2.0
import bindingplayground.SupplierView
import io.schelm.binding.Requires

events << 'application:body'
@Requires('playground/supplier-view') SupplierView view
observed << view
