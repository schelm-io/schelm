// SPDX-License-Identifier: Apache-2.0
package bindingfixture.supplier

import io.schelm.binding.BindingNames
import io.schelm.api.Application
import io.schelm.projection.Canvas
import io.schelm.projection.Donor
import io.schelm.projection.From
import io.schelm.renderscript.FromBinding
import io.schelm.binding.Requires

@Canvas(from = { alternate })
class RenderView {
    @Donor @Requires(value = 'fixture/alternate', type = Message) Message alternate
    @FromBinding('model') Application application
    @Deprecated @Donor @Requires(BindingNames.DEFAULT_NAME) Message message

    String label
    @From({ message }) Message borrowed
    @From({ application.version + '/' + message.text() + '/' + alternate.text() }) String text
}
