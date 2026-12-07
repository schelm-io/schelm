// SPDX-License-Identifier: Apache-2.0
import bindingfixture.supplier.Message
import io.schelm.renderexec.RunKey

@Override
Set<RunKey<?>> provides() {
    [new RunKey<>('type/bindingfixture.supplier.Message', Message), new RunKey<>('fixture/alternate', Message)] as Set
}

this.shared.value(new RunKey<>('type/bindingfixture.supplier.Message', Message), new Message('primary'))
this.shared.value(new RunKey<>('fixture/alternate', Message), new Message('alternate'))
