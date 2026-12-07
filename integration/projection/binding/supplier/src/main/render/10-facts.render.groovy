// SPDX-License-Identifier: Apache-2.0
import bindingfixture.supplier.Message
import io.schelm.renderexec.RunKey

@Override
Set<RunKey<?>> provides() {
    [RunKey.forType(Message), new RunKey<Message>('fixture/alternate', Message)] as Set
}

this.shared.value(RunKey.forType(Message), new Message('primary'))
this.shared.value(new RunKey<Message>('fixture/alternate', Message), new Message('alternate'))
