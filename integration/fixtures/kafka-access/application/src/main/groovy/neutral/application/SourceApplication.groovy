// SPDX-License-Identifier: Apache-2.0
package neutral.application

import com.blackbuild.klum.ast.*
import io.schelm.api.*
import io.schelm.ops.OpsEnvironment
import neutral.supplier.SourceKafka

@DSL class SourceApplication extends Application {
    @Required @Field(FieldType.LINK) OpsEnvironment environment
    @FactBinding SourceKafka messaging
}

@DSL class SourceEnvironments implements EnvironmentDefinition {
    Map<String, OpsEnvironment> environments
}
