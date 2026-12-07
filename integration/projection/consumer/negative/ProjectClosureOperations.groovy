// SPDX-License-Identifier: Apache-2.0
package playground

import io.schelm.projection.From
import io.schelm.projection.Donor
import io.schelm.projection.Project
import io.schelm.projection.Canvas

@Canvas
class ProjectClosureOperations {
    @Donor Inputs source

    @From({ source.topics }) @Project({ it.name = 'changed'; it.name }) List<String> assignment
    @From({ source.topics }) @Project({ int count = 0; ++count; it.name }) List<String> prefix
    @From({ source.topics }) @Project({ int count = 0; count++; it.name }) List<String> postfix
    @From({ source.topics }) @Project({ decorate(it.name) }) List<String> implicitReceiver

    private String decorate(String value) { value + '!' }
}
