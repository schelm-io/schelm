// SPDX-License-Identifier: Apache-2.0
package neutral.application

import com.blackbuild.klum.ast.*
import com.blackbuild.klum.ast.layer3.AutoCreate
import io.schelm.api.*
import neutral.supplier.SourceKafka

@DSL class SourceApplication extends Application {
    @AutoCreate SourceKafka messaging
}
