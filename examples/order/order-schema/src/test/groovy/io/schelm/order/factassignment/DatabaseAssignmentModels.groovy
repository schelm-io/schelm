// SPDX-License-Identifier: Apache-2.0
package io.schelm.order.factassignment

import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Field
import com.blackbuild.klum.ast.FieldType
import com.blackbuild.klum.ast.Required
import com.blackbuild.klum.ast.Validate
import com.blackbuild.klum.ast.layer3.AutoCreate
import com.blackbuild.klum.ast.layer3.AutoLink
import com.blackbuild.klum.ast.runtime.KlumBuilderSupport
import com.blackbuild.klum.ast.runtime.LifecycleParticipant
import io.schelm.api.Application
import io.schelm.api.Environment
import io.schelm.api.EnvironmentDefinition
import io.schelm.api.Fact
import io.schelm.api.KafkaFacts
import io.schelm.api.Postgres
import io.schelm.api.PostgresFacts

import java.lang.annotation.ElementType
import java.lang.annotation.Retention
import java.lang.annotation.RetentionPolicy
import java.lang.annotation.Target

// Operations supplies the inventory. These field names are local to a stage.
@DSL
class DatabaseEnvironment extends Environment {
    PostgresFacts pgA
    PostgresFacts pgB
    PostgresFacts pgC
    KafkaFacts messaging
}

@DSL
class DatabaseEnvironments implements EnvironmentDefinition {
    Map<String, DatabaseEnvironment> environments
}

// The Supplier exposes an input name alongside the inherited typed facts LINK.
@DSL
class AssignedPostgres extends Postgres {
    String factName
}

@DSL
abstract class DatabaseApplication extends Application {
    @Required
    @Field(FieldType.LINK)
    DatabaseEnvironment environment

    @Validate
    void databaseLinksAgreeWithSelection() {
        if (environment == null) return

        Map<String, Fact> available = environment.facts
        getAllDomains(AssignedPostgres).each { role, database ->
            String target = "${environment.name}/${getClass().simpleName}.${role}"
            if (database.factName == null) {
                assert available.values().any { database.facts.is(it) }:
                    "${target}: explicit PostgreSQL link is outside the selected Environment"
            } else {
                PostgresFacts selected = AssignPostgresHandler.select(available, database.factName, target)
                assert database.facts.is(selected):
                    "${target}: explicit PostgreSQL link conflicts with requested Fact '${database.factName}'"
            }
        }
    }
}

// Application Development declares which roles each application needs.
@DSL
class OrderDatabaseApplication extends DatabaseApplication {
    @AutoCreate @AssignPostgres AssignedPostgres database
    @AutoCreate @AssignPostgres AssignedPostgres audit
}

@DSL
class BillingDatabaseApplication extends DatabaseApplication {
    @AutoCreate @AssignPostgres AssignedPostgres database
}

// Local to this example. The Engine's FactBinding remains unchanged.
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.FIELD)
@LifecycleParticipant.Mutator(phase = AutoLink, handler = AssignPostgresHandler)
@interface AssignPostgres {}

final class AssignPostgresHandler implements LifecycleParticipant.MutationHandler<AssignPostgres> {
    @Override
    void mutate(LifecycleParticipant.MutationContext<AssignPostgres> context) {
        def application = context.containingBuilder
        def environment = application.environment
        def database = context.targetBuilder
        if (environment == null || database.facts != null) return

        String applicationType = KlumBuilderSupport.of(application).modelType.simpleName
        String target = "${environment.name}/${applicationType}.${context.fieldName}"
        database.facts(select(environment.facts, database.factName, target))
    }

    static PostgresFacts select(Map<String, Fact> available, String factName, String target) {
        if (factName == null || factName.isBlank()) {
            throw new IllegalArgumentException("${target}: PostgreSQL Fact name required")
        }
        Fact fact = available[factName]
        if (fact == null) {
            def names = available.findAll { _, value -> value instanceof PostgresFacts }.keySet().sort()
            throw new IllegalArgumentException("${target}: unknown or unconfigured Fact '${factName}'; available PostgreSQL Facts: ${names}")
        }
        if (!(fact instanceof PostgresFacts)) {
            throw new IllegalArgumentException("${target}: Fact '${factName}' has type ${fact.class.simpleName}; expected PostgresFacts")
        }
        (PostgresFacts) fact
    }
}
