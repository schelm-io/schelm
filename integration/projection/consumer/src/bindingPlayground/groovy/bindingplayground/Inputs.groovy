// SPDX-License-Identifier: Apache-2.0
package bindingplayground

import com.blackbuild.klum.ast.DSL
import groovy.transform.CompileStatic
import io.schelm.api.Application
import io.schelm.projection.Donor
import io.schelm.projection.Projection
import io.schelm.projection.Take
import io.schelm.renderexec.RunKey
import io.schelm.renderexec.RunValues

@DSL
class PlaygroundModel extends Application {}

record Endpoint(String address) {}

@Projection
class SupplierView {
    @Donor PlaygroundModel model
    @Donor Endpoint primary
    @Donor Endpoint fallback
    @Take({ model.version + '/' + primary.address() + '/' + fallback.address() }) String route
}

record SupplierInputs(PlaygroundModel model, Endpoint primary, Endpoint fallback) {}

@CompileStatic
class SupplierPlan {
    // Fixture spellings. The apparent default is still an explicit RunKey.
    static final RunKey<Endpoint> DEFAULT_ENDPOINT = new RunKey<>("type/${Endpoint.name}".toString(), Endpoint)
    static final RunKey<Endpoint> FALLBACK_ENDPOINT = new RunKey<>('playground/fallback', Endpoint)
    static final RunKey<SupplierView> VIEW = new RunKey<>('playground/supplier-view', SupplierView)

    static Set<RunKey<?>> requires() {
        Set.<RunKey<?>>of(DEFAULT_ENDPOINT, FALLBACK_ENDPOINT)
    }

    static SupplierInputs resolve(Binding binding, RunValues shared) {
        new SupplierInputs(PlaygroundModel.cast(binding.getVariable('model')),
            shared.require(DEFAULT_ENDPOINT), shared.require(FALLBACK_ENDPOINT))
    }
}

@CompileStatic
class SupplierFactory {
    static SupplierView create(Binding binding, RunValues shared) {
        SupplierInputs inputs = SupplierPlan.resolve(binding, shared)
        new SupplierView(inputs.model(), inputs.primary(), inputs.fallback())
    }
}
