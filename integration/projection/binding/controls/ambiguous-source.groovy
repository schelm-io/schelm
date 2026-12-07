// SPDX-License-Identifier: Apache-2.0
import bindingfixture.supplier.Ambiguous

@Override
protected Set<Class<?>> projectionTypes() { [Ambiguous] as Set }

throw new AssertionError('declaration-control-body-executed')
