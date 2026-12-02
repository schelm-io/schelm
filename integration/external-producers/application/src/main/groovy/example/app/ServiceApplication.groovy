// SPDX-License-Identifier: Apache-2.0
package example.app

import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Field
import com.blackbuild.klum.ast.FieldType
import io.schelm.api.Application
import example.ops.Platform
import example.supplier.Settings

/** Concrete Application contract. Workload image versions remain caller inputs. */
@DSL class ServiceApplication extends Application {
    @Field(FieldType.LINK) Platform environment
    Settings settings
    String label = 'example'
}
