// SPDX-License-Identifier: Apache-2.0
package example

import childmodel.PublishedTopic
import io.schelm.projection.Donor
import io.schelm.projection.Project
import io.schelm.projection.Projection

class IncompatibleBinaryInputs {
    List<Database> databases
    Set<Database> databaseSet
    Map<String, Database> databaseMap
}

@Projection
class BinaryWrongElements {
    @Donor IncompatibleBinaryInputs source
    @Project({ source.databases }) List<PublishedTopic> list
    @Project({ source.databaseSet }) Set<PublishedTopic> set
    @Project({ source.databaseMap }) Map<String, PublishedTopic> map
}
