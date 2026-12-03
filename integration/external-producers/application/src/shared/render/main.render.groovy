// SPDX-License-Identifier: Apache-2.0
import io.schelm.renderexec.RunKey
import example.supplier.Messages
import example.supplier.SharedMessage

@Override
Set<RunKey<?>> provides() { [SharedMessage.MESSAGE, new RunKey('private-leaf/message', String)] as Set }

String message = Messages.text() + '/' + model.label
this.shared.value(SharedMessage.MESSAGE, new SharedMessage(message))
this.shared.value(new RunKey('private-leaf/message', String), message)
