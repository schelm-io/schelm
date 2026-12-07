// SPDX-License-Identifier: Apache-2.0
package example

import childmodel.PublishedTopic
import io.schelm.projection.From
import io.schelm.projection.Donor
import io.schelm.projection.Project
import io.schelm.projection.Canvas

class IncompatibleBinaryInputs {
    List<Database> databases
    Set<Database> databaseSet
    Map<String, Database> databaseMap
}

@Canvas
class BinaryWrongElements {
    @Donor IncompatibleBinaryInputs source
    @From({ source.databases }) @Project List<PublishedTopic> list
    @From({ source.databaseSet }) @Project Set<PublishedTopic> set
    @From({ source.databaseMap }) @Project Map<String, PublishedTopic> map
}
