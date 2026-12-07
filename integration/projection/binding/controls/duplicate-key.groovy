// SPDX-License-Identifier: Apache-2.0
import bindingfixture.supplier.Message
import io.schelm.renderexec.RunKey

@Override
Set<RunKey<?>> provides() { [new RunKey<>('type/bindingfixture.supplier.Message', Message)] as Set }

throw new AssertionError('declaration-control-body-executed')
