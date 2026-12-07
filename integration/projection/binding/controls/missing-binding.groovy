// SPDX-License-Identifier: Apache-2.0
import bindingfixture.supplier.MissingBindingView

@Override
protected Set<Class<?>> projectionTypes() { [MissingBindingView] as Set }

throw new AssertionError('declaration-control-body-executed')
