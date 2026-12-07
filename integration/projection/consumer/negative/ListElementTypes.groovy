// SPDX-License-Identifier: Apache-2.0
package example

import io.schelm.projection.From
import io.schelm.projection.Donor
import io.schelm.projection.Project
import io.schelm.projection.Canvas

class ListInputs {
    List<Database> databases
    List<GString> names
}

@Canvas
class ListTopicChild {
    @Donor ResolvedTopic topic
}

@Canvas
class ListNameChild {
    @Donor String name
}

@Canvas
class ListElementTypes {
    @Donor ListInputs input
    @From({ input.databases }) @Project List<ListTopicChild> topics
    @From({ input.names }) @Project List<ListNameChild> names
}
