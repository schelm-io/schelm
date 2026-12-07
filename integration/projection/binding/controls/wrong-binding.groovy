// SPDX-License-Identifier: Apache-2.0
import bindingfixture.supplier.WrongBindingView

@Override
protected Set<Class<?>> projectionTypes() { [WrongBindingView] as Set }

throw new AssertionError('declaration-control-body-executed')
