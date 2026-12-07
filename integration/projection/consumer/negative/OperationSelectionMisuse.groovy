// SPDX-License-Identifier: Apache-2.0
package playground

import example.LiveEndpoint
import io.schelm.projection.Donor
import io.schelm.projection.From
import io.schelm.projection.Project
import io.schelm.projection.Canvas
import io.schelm.projection.Wrap

@Canvas
class OperationSelectionMisuse {
    @Donor Catalog source
    @From({ source.topics }) @Project(value = { it.name }, with = { [] }) List<Topic> mixedContext
    @From({ source.topics.toSet() }) @Project({ it.name }) Set<String> setMapping
    @Wrap(members = ['host']) private LiveEndpoint wrapWithoutSource
}
