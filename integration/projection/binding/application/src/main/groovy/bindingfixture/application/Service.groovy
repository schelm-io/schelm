// SPDX-License-Identifier: Apache-2.0
package bindingfixture.application

import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Field
import com.blackbuild.klum.ast.FieldType
import example.ops.Platform
import io.schelm.api.Application

@DSL class Service extends Application {
    @Field(FieldType.LINK) Platform environment
}
