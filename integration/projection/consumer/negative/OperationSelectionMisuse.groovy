// SPDX-License-Identifier: Apache-2.0
package playground

import example.LiveEndpoint
import io.schelm.projection.Donor
import io.schelm.projection.From
import io.schelm.projection.Project
import io.schelm.projection.Projection
import io.schelm.projection.Wrap

@Projection
class OperationSelectionMisuse {
    @Donor Catalog source
    @From({ source.topics }) @Project(wholeCollection = true) List<Topic> missingOperation
    @From({ source.topics.toSet() }) @Project({ it.name }) Set<String> setMapping
    @Wrap(members = ['host']) private LiveEndpoint wrapWithoutSource
}
