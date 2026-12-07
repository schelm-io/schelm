// SPDX-License-Identifier: Apache-2.0
package example

import io.schelm.projection.Donor
import io.schelm.projection.Forward
import io.schelm.projection.Project
import io.schelm.projection.Projection
import io.schelm.projection.Take

@Projection
class WrappedDelivery {
    @Donor DeliveryModel donor
    @Forward(value = { donor }, members = ['label', 'renameLabel']) private DeliveryModel root
    @Forward(value = { donor.route.endpoint }, members = ['host', 'describe']) private LiveEndpoint endpoint
    @Take({ donor.label }) String capturedLabel
    @Take({ donor.route.endpoint }) LiveEndpoint borrowedEndpoint
    @Project({ donor.route.endpoint }) EndpointSnapshot snapshot
    String localNote
}

@Projection
class EndpointSnapshot {
    @Donor LiveEndpoint endpoint
    @Take({ endpoint.host }) String host
}

@Projection
class RootDeliveryView {
    @Donor DeliveryModel donor
    @Forward(value = { donor }, members = ['label']) private DeliveryModel root
}

class DeliveryModel {
    String label
    DeliveryRoute route

    void renameLabel(String value) { label = value }
}

class DeliveryRoute {
    LiveEndpoint endpoint
}

class LiveEndpoint {
    String host
    Exception getterFailure
    Exception methodFailure

    String getHost() {
        if (getterFailure != null) throw getterFailure
        this.@host
    }

    String describe(String prefix) {
        if (methodFailure != null) throw methodFailure
        prefix + host
    }
}
