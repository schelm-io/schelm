// SPDX-License-Identifier: Apache-2.0
import bindingfixture.supplier.Message
import io.schelm.renderexec.RunKey

@Override
Set<RunKey<?>> provides() {
    [new RunKey<>(RunKey.forType(Message).name(), String), new RunKey<>('fixture/alternate', Message)] as Set
}

throw new AssertionError('declaration-control-body-executed')
