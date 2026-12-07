// SPDX-License-Identifier: Apache-2.0
package example

import io.schelm.projection.Donor
import io.schelm.projection.Wrap
import io.schelm.projection.Project
import io.schelm.projection.Canvas
import io.schelm.projection.From

@Canvas
class WrappedDelivery {
    @Donor DeliveryModel donor
    @From({ donor }) @Wrap(members = ['label', 'renameLabel']) private DeliveryModel root
    @From({ donor.route.endpoint }) @Wrap(members = ['host', 'describe']) private LiveEndpoint endpoint
    @From({ donor.label }) String capturedLabel
    @From({ donor.route.endpoint }) LiveEndpoint borrowedEndpoint
    @From({ donor.route.endpoint }) @Project EndpointSnapshot snapshot
    String localNote
}

@Canvas
class EndpointSnapshot {
    @Donor LiveEndpoint endpoint
    @From({ endpoint.host }) String host
}

@Canvas
class RootDeliveryView {
    @Donor DeliveryModel donor
    @From({ donor }) @Wrap(members = ['label']) private DeliveryModel root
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
