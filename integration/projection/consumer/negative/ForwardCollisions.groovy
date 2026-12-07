// SPDX-License-Identifier: Apache-2.0
package example

import io.schelm.projection.Donor
import io.schelm.projection.Wrap
import io.schelm.projection.Canvas
import io.schelm.projection.From

@Canvas
class DonorCollision {
    @Donor DeliveryModel label
    @From({ label }) @Wrap(members = ['label']) private DeliveryModel root
}

@Canvas
class LocalPropertyCollision {
    @Donor DeliveryModel donor
    String host
    @From({ donor.route.endpoint }) @Wrap(members = ['getHost']) private LiveEndpoint endpoint
}

@Canvas
class ProjectedPropertyCollision {
    @Donor DeliveryModel donor
    @From({ donor.label }) String label
    @From({ donor }) @Wrap(members = ['label']) private DeliveryModel root
}

@Canvas
class AuthoredMethodCollision {
    @Donor DeliveryModel donor
    void renameLabel(String value) {}
    @From({ donor }) @Wrap(members = ['renameLabel']) private DeliveryModel root
}

@Canvas
class ForwardCollisions {
    @Donor DeliveryModel donor
    @From({ donor.route.endpoint }) @Wrap(members = ['describe']) private LiveEndpoint first
    @From({ donor.route.endpoint }) @Wrap(members = ['describe']) private LiveEndpoint second
}

@Canvas
class ExplicitSetterForwarding {
    @Donor DeliveryModel donor
    @From({ donor }) @Wrap(members = ['setLabel']) private DeliveryModel root
}
