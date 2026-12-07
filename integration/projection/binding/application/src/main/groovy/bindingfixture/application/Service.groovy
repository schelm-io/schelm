// SPDX-License-Identifier: Apache-2.0
package bindingfixture.application

import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Field
import com.blackbuild.klum.ast.FieldType
import io.schelm.api.Application
import io.schelm.ops.OpsEnvironment

@DSL class Service extends Application {
    @Field(FieldType.LINK) OpsEnvironment environment
}
