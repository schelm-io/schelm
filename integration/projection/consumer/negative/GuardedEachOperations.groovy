// SPDX-License-Identifier: Apache-2.0
package playground

import io.schelm.projection.Donor
import io.schelm.projection.Project
import io.schelm.projection.Projection

@Projection
class GuardedEachOperations {
    @Donor Inputs source

    @Project(value = { source.topics }, values = true, each = { it.name = 'changed'; it.name }) List<String> assignment
    @Project(value = { source.topics }, values = true, each = { int count = 0; ++count; it.name }) List<String> prefix
    @Project(value = { source.topics }, values = true, each = { int count = 0; count++; it.name }) List<String> postfix
    @Project(value = { source.topics }, values = true, each = { decorate(it.name) }) List<String> implicitReceiver

    private String decorate(String value) { value + '!' }
}
