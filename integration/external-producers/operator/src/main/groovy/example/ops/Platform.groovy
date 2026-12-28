// SPDX-License-Identifier: Apache-2.0
package example.ops

import com.blackbuild.klum.ast.DSL
import io.schelm.api.Environment
import io.schelm.api.PlatformFacts

/** Platform-owned input contract; concrete values belong to Operations Models. */
@DSL class Platform extends Environment {
    PlatformFacts platform
}
