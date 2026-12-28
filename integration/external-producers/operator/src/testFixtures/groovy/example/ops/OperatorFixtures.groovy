// SPDX-License-Identifier: Apache-2.0
package example.ops

/** Operations owns the values and the explicit selection of this minimal valid context. */
final class OperatorFixtures {
    static Platform environment() { Platform.Create.With('fixture') { platform { zone 'fixture-region' } } }
}
