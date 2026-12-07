// SPDX-License-Identifier: Apache-2.0
package example

import io.schelm.projection.Donor
import io.schelm.projection.Forward
import io.schelm.projection.Canvas
import io.schelm.projection.Take

@Canvas
class DonorCollision {
    @Donor DeliveryModel label
    @Forward(value = { label }, members = ['label']) private DeliveryModel root
}

@Canvas
class LocalPropertyCollision {
    @Donor DeliveryModel donor
    String host
    @Forward(value = { donor.route.endpoint }, members = ['getHost']) private LiveEndpoint endpoint
}

@Canvas
class ProjectedPropertyCollision {
    @Donor DeliveryModel donor
    @Take({ donor.label }) String label
    @Forward(value = { donor }, members = ['label']) private DeliveryModel root
}

@Canvas
class AuthoredMethodCollision {
    @Donor DeliveryModel donor
    void renameLabel(String value) {}
    @Forward(value = { donor }, members = ['renameLabel']) private DeliveryModel root
}

@Canvas
class ForwardCollisions {
    @Donor DeliveryModel donor
    @Forward(value = { donor.route.endpoint }, members = ['describe']) private LiveEndpoint first
    @Forward(value = { donor.route.endpoint }, members = ['describe']) private LiveEndpoint second
}

@Canvas
class ExplicitSetterForwarding {
    @Donor DeliveryModel donor
    @Forward(value = { donor }, members = ['setLabel']) private DeliveryModel root
}
