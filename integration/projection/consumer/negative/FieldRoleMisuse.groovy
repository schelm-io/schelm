// SPDX-License-Identifier: Apache-2.0
package playground

import example.LiveEndpoint
import io.schelm.projection.*
import static io.schelm.projection.Role.Type.*

@Canvas(from = { topic })
class FieldRoleMisuse {
    @Donor TopicSettings topic
    @Role(UNMANAGED) @From({ topic.name }) String capture
    @Role(UNMANAGED) @Project({ it.toString() }) String projection
    @Role(UNMANAGED) @Wrap(members = ['host']) private LiveEndpoint endpoint
    @Role(CONTRIBUTED) @Project String construction
    @Role(CONTRIBUTED) @Wrap(members = ['host']) private LiveEndpoint contributedEndpoint
    @Role(CONTRIBUTED) static String shared
}

@Canvas
class MissingDerivedSource {
    @Donor TopicSettings topic
    @Role String declared
    @Role(DERIVED) String explicit
}
