// SPDX-License-Identifier: Apache-2.0
import example.supplier.Messages
import example.supplier.SharedMessage
import io.schelm.renderscript.Provides

@Provides('private-leaf/message') String message = Messages.text() + '/' + model.label
@Provides('example-supplier/message') SharedMessage sharedMessage = new SharedMessage(message)
