// SPDX-License-Identifier: Apache-2.0
import example.render.SupplierPrefix
import example.supplier.Messages

class Adhoc { String value }
// Compilation must neither require a deployment Binding nor run this body.
if (!binding.hasVariable('testRecorder'))
    throw new AssertionError('render-validation-executed-entry-body')
assert !binding.hasVariable('assigned')
assigned = 'private binding'
testRecorder.add([script: this, prefix: SupplierPrefix.value(), message: Messages.text(), view: new Adhoc(value: 'source')])
