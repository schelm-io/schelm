// SPDX-License-Identifier: Apache-2.0
package io.schelm.order.factassignment

import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Required
import com.blackbuild.klum.ast.layer3.AutoCreate
import io.schelm.api.*

@DSL class DatabaseEnvironment extends Environment {
    PostgresFacts pgA
    PostgresFacts pgB
    PostgresFacts pgC
    KafkaFacts messaging
}

@DSL class DatabaseEnvironments implements EnvironmentDefinition {
    Map<String, DatabaseEnvironment> environments
}

@DSL class Store extends Postgres {
    @Required @AutoCreate DmlAccess runtime
}

@DSL class Records extends DomainProvider {
    @Required @AutoCreate Store archive
}

@DSL class OrderDatabaseApplication extends Application {
    @Required @AutoCreate Store database
    @Required @AutoCreate Records records
}

@DSL class BillingDatabaseApplication extends Application {
    @Required @AutoCreate Store database
}
