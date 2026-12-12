// SPDX-License-Identifier: Apache-2.0
package bindingplayground

import com.blackbuild.klum.ast.DSL
import groovy.transform.CompileStatic
import io.schelm.api.Application
import io.schelm.projection.Donor
import io.schelm.projection.Canvas
import io.schelm.projection.From

@DSL
class PlaygroundModel extends Application {}

record Endpoint(String address) {}

@Canvas
class SupplierView {
    @Donor PlaygroundModel model
    @Donor Endpoint primary
    @Donor Endpoint fallback
    @From({ model.version + '/' + primary.address() + '/' + fallback.address() }) String route
}

record SupplierInputs(PlaygroundModel model, Endpoint primary, Endpoint fallback) {}

@CompileStatic
class SupplierFactory {
    static SupplierView create(PlaygroundModel model, Endpoint primary, Endpoint fallback) {
        new SupplierView(model, primary, fallback)
    }
}
