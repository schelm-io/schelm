// SPDX-License-Identifier: Apache-2.0
import bindingfixture.supplier.Message
import io.schelm.renderexec.RunKey

this.shared.value(new RunKey<>('type/bindingfixture.supplier.Message', Message), new Message('duplicate'))
