// SPDX-License-Identifier: Apache-2.0
package inspection.operator

import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Required
import com.blackbuild.klum.ast.Validate
import inspection.contract.Endpoint
import io.schelm.api.Environment
import io.schelm.api.Fact
import io.schelm.api.FactEntry
import io.schelm.api.FactInventory
import io.schelm.api.FactProvider
import io.schelm.binding.Provides

import static inspection.contract.Observation.record

@DSL
class Stage extends Environment {
    @Required String zone
    FixedEndpoint primary
    FixedEndpoint duplicate
    PendingEndpoint pending
    AuthoredEndpoint authored
    EndpointGroup endpoints

    @Validate void observeCompletion() { record('environment', this) }

    @Override
    protected Map<String, FactProvider> factGroups() { [endpoints: endpoints] }

    @Override
    FactInventory inspectFactInventory(String source) {
        def inventory = super.inspectFactInventory(source)
        record('inventory', inventory)
        inventory
    }

    @Override
    FactInventory factInventory(String source) {
        record('strict inventory', this)
        super.factInventory(source)
    }
}

@DSL
class EndpointGroup implements FactProvider {
    String availableHandle
    FixedEndpoint available
    String pendingHandle
    PendingEndpoint undecided

    @Override
    Iterable<FactEntry> factEntries() {
        [FactEntry.model(availableHandle, available, ['available']),
         FactEntry.model(pendingHandle, undecided, ['undecided'])]
    }
}

@DSL
abstract class DescribedEndpoint extends Fact implements Endpoint {
    String host
    String description
}

@DSL
@Provides.List([@Provides(value = 'inventory.primary', type = Endpoint),
                @Provides(value = 'inventory.alias', type = Endpoint)])
class FixedEndpoint extends DescribedEndpoint {
    boolean failDescription

    @Override
    String getDescription() {
        if (failDescription) throw new IllegalStateException('authored description failure')
        super.getDescription()
    }
}

@DSL
@Provides(from = 'dynamicAddress', type = Endpoint)
class PendingEndpoint extends Fact implements Endpoint {
    String host

    String getDynamicAddress() {
        record('computed publication', this)
        'inventory.generated'
    }
}

@DSL
@Provides(from = 'address', type = Endpoint)
class AuthoredEndpoint extends Fact implements Endpoint {
    String host
    String address
}
