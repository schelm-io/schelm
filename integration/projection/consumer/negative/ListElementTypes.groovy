// SPDX-License-Identifier: Apache-2.0
package example

import io.schelm.projection.Donor
import io.schelm.projection.Project
import io.schelm.projection.Projection

class ListInputs {
    List<Database> databases
    List<GString> names
}

@Projection
class ListTopicChild {
    @Donor ResolvedTopic topic
}

@Projection
class ListNameChild {
    @Donor String name
}

@Projection
class ListElementTypes {
    @Donor ListInputs input
    @Project({ input.databases }) List<ListTopicChild> topics
    @Project({ input.names }) List<ListNameChild> names
}
