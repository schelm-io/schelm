// SPDX-License-Identifier: Apache-2.0
package io.schelm.runtime

import com.blackbuild.klum.ast.DSL
import io.schelm.api.*
import io.schelm.renderer.AppOpPreparer
import io.schelm.renderexec.RunKey
import io.schelm.renderscript.Provides
import io.schelm.renderscript.fixtures.DatabaseProvider
import io.schelm.renderscript.fixtures.DatabaseProvider.DatabaseDetails
import io.schelm.renderscript.fixtures.InheritedDatabaseProvider
import spock.lang.Issue
import spock.lang.See
import spock.lang.Specification
import spock.lang.Tag

class AppOpPreparationSpec extends Specification {
    def 'only declared Provides methods are invoked once after the pair completes'() {
        given:
        def application = Source.Create.With { version '1' }
        def environment = Platform.Create.With('test') {}
        def loader = getClass().classLoader

        when:
        def result = AppOpPreparation.prepare(new Preparer(), new PackageMetadata('example', [:]),
            application, environment, loader)

        then:
        result.view().application.is(application)
        result.view().environment.is(environment)
        result.view().reads == 2
        def values = result.values().values().collectEntries { [(it.key()): it.value()] }
        values.keySet() == [RunKey.forType(Environment), new RunKey('example/application', Application)] as Set
        values[RunKey.forType(Environment)].is(environment)
        values[new RunKey('example/application', Application)].is(application)
    }

    @Tag('documentary')
    @See('https://github.com/schelm-io/schelm/blob/main/docs/contracts/script-package-renderer.md#provides-on-an-interface')
    @Issue('https://github.com/schelm-io/schelm/issues/112')
    def 'a DatabaseProvider getter publishes under the declared interface return type'() {
        given:
        DatabaseDetails details = new ResolvedDatabase(endpoint: 'pg.test')
        def view = new InterfaceDatabaseView(details: details)

        when:
        def values = prepareView(view).values().values()

        then:
        values.size() == 1
        values.first().key() == RunKey.forType(DatabaseDetails)
        values.first().value().is(details)
        view.reads == 1
    }

    def 'a direct declaration and identical overrides provide the same single value'() {
        given:
        DatabaseDetails details = new ResolvedDatabase(endpoint: 'pg.test')
        def direct = new DirectDatabaseView(details: details)
        def override = new ExplicitDatabaseView(details: details)

        when:
        def values = [direct, override].collect { prepareView(it).values().values() }

        then:
        values.each { provided ->
            assert provided*.key() == [RunKey.forType(DatabaseDetails)]
            assert provided.first().value().is(details)
        }
        direct.reads == 1
        override.reads == 1
    }

    def 'uses a public implementation of a getter declared on a package-private parent interface'() {
        given:
        DatabaseDetails details = new ResolvedDatabase(endpoint: 'pg.test')

        when:
        def values = prepareView(new InheritedDatabaseView(details: details)).values().values()

        then:
        values*.key() == [new RunKey('example/inherited-database', DatabaseDetails)]
        values.first().value().is(details)
    }

    def 'conflicting interfaces for the same getter fail before reading it'() {
        when:
        prepareView(new ConflictingDatabaseView())

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message.contains('Conflicting @Provides declarations for getDatabaseDetails')
        failure.message.contains(DatabaseProvider.name)
        failure.message.contains(OtherDatabaseProvider.name)
    }

    private def prepareView(Object view) {
        AppOpPreparation.prepare({ metadata, application, environment -> view } as AppOpPreparer,
            new PackageMetadata('example', [:]), Source.Create.With { version '1' },
            Platform.Create.With('test') {}, getClass().classLoader)
    }

    static final class ResolvedDatabase implements DatabaseDetails {
        String endpoint
    }

    interface PrimaryDatabaseProvider extends DatabaseProvider {}
    interface ReadOnlyDatabaseProvider extends DatabaseProvider {}

    static final class InterfaceDatabaseView implements PrimaryDatabaseProvider, ReadOnlyDatabaseProvider {
        ResolvedDatabase details
        int reads

        @Override ResolvedDatabase getDatabaseDetails() { ++reads; details }
    }

    static final class DirectDatabaseView {
        DatabaseDetails details
        int reads

        @Provides DatabaseDetails getDatabaseDetails() { ++reads; details }
    }

    static final class ExplicitDatabaseView implements DatabaseProvider {
        ResolvedDatabase details
        int reads

        @Override @Provides(type = DatabaseDetails)
        ResolvedDatabase getDatabaseDetails() { ++reads; details }
    }

    static final class InheritedDatabaseView implements InheritedDatabaseProvider {
        ResolvedDatabase details

        @Override ResolvedDatabase getDatabaseDetails() { details }
    }

    interface OtherDatabaseProvider {
        @Provides('example/other-database') DatabaseDetails getDatabaseDetails()
    }

    static final class ConflictingDatabaseView implements DatabaseProvider, OtherDatabaseProvider {
        @Override DatabaseDetails getDatabaseDetails() { throw new AssertionError('conflict reached the getter') }
    }

    static final class Preparer implements AppOpPreparer<Source, Platform> {
        @Override Object prepare(PackageMetadata metadata, Source application, Platform environment) {
            new PreparedView(application: application, environment: environment)
        }
    }

    static final class PreparedView {
        Source application
        Platform environment
        int reads

        @Provides Environment deployment() { ++reads; environment }

        @Provides(value = 'example/application', type = Application)
        Source source() { ++reads; application }

        String unusedGetter() { throw new AssertionError('unmarked access') }
    }
}

@DSL class Source extends Application {}
@DSL class Platform extends Environment {}
