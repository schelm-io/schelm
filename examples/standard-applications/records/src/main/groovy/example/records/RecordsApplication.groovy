// SPDX-License-Identifier: Apache-2.0
package example.records

import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Required
import com.blackbuild.klum.ast.Struct
import io.schelm.api.Application
import io.schelm.api.ApplicationDomain

@DSL
class RecordsApplication extends Application {
    @Required @Struct.Required String serviceName
    @Required @Struct.Required Connector connector
    String resourceNamespace
}

@DSL
class Connector extends ApplicationDomain {
    @Required @Struct.Required String version
}
