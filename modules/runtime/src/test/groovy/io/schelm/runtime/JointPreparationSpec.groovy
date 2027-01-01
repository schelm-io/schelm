// SPDX-License-Identifier: Apache-2.0
package io.schelm.runtime

import com.blackbuild.klum.ast.DSL
import io.schelm.api.*
import io.schelm.renderer.JointPreparer
import io.schelm.renderer.PackageRenderContext
import io.schelm.renderer.PreparedValueProvider
import io.schelm.renderexec.PreparedProvisionFailure
import io.schelm.renderexec.PreparedValues
import io.schelm.renderexec.RunKey
import io.schelm.binding.Provides
import io.schelm.renderscript.fixtures.DatabaseProvider
import io.schelm.renderscript.fixtures.DatabaseProvider.DatabaseDetails
import io.schelm.renderscript.fixtures.InheritedDatabaseProvider
import spock.lang.Issue
import spock.lang.See
import spock.lang.Specification
import spock.lang.Tag

class JointPreparationSpec extends Specification {
    def 'unclaimed assignments reject the view before its provides getters run'() {
        given:
        def metadata = new PackageMetadata('example', [:])
        def environment = Platform.Create.With('test') {}
        def application = Source.Create.With { version '1' }
        def assignments = FactAssignments.Create.With('example') { roles unused: 'example-fact' }
        def view = new PreparedView(application: application, environment: environment)
        def preparer = { selectedMetadata, selectedApplication, selectedEnvironment, bindings -> view } as JointPreparer

        when:
        JointPreparation.prepare(preparer, metadata, application, environment,
            FactBindings.forPackage(environment, metadata.id, assignments), getClass().classLoader)

        then:
        def failure = thrown(FactSelectionFailure)
        failure.reason == FactSelectionFailure.Reason.UNKNOWN_ROLE
        view.reads == 0

        when:
        JointPreparation.prepare(null, metadata, application, environment,
            FactBindings.forPackage(environment, metadata.id, assignments), getClass().classLoader)

        then:
        def trivial = thrown(IllegalArgumentException)
        trivial.message.contains('Trivial preparation')
    }

    @Tag('documentary')
    @See('https://github.com/schelm-io/schelm/blob/main/docs/contracts/script-package-renderer.md#joint-preparation-and-provisions')
    @Issue('https://github.com/schelm-io/schelm/issues/109')
    def 'the render context exposes the prepared view and its checked values'() {
        given:
        def application = Source.Create.With { version '1' }
        def environment = Platform.Create.With('test') {}
        def loader = getClass().classLoader
        def context = new PackageRenderContext(null, [:], null, [], [], 'example', null, null, null, null)

        when:
        def result = JointPreparation.prepare(new Preparer(), new PackageMetadata('example', [:]),
            application, environment, FactBindings.forPackage(environment, 'example', null), loader)
        def invocation = context.forInvocation(loader, result)

        then:
        invocation.preparationResult().is(result)
        invocation.requirePreparedView(PreparedView).is(result.view())
        result.view().application.is(application)
        result.view().environment.is(environment)
        result.view().reads == 2
        def values = result.values().values().collectEntries { [(it.key()): it.value()] }
        values.keySet() == [RunKey.forType(Environment), new RunKey('example/application', Application)] as Set
        values[RunKey.forType(Environment)].is(environment)
        values[new RunKey('example/application', Application)].is(application)

        when:
        def trivial = context.forInvocation(loader, null)
        assert trivial.preparationResult() == null
        trivial.requirePreparedView(PreparedView)

        then:
        thrown(IllegalStateException)
    }

    @Tag('documentary')
    @See('https://github.com/schelm-io/schelm/blob/main/docs/contracts/script-package-renderer.md#provide-values-explicitly')
    @Issue('https://github.com/schelm-io/schelm/issues/109')
    def 'an explicit provision carries the original Fact under its exact contract and key'() {
        given:
        DatabaseDetails details = new ResolvedDatabase(endpoint: 'pg.dev')
        def view = new ExplicitProvisions(details)

        when:
        def result = prepareView(view)

        then:
        result.view().is(view)
        result.values().values().size() == 1
        def provision = result.values().values().first()
        provision.key() == new RunKey('records/primary', DatabaseDetails)
        provision.key().type().is(DatabaseDetails)
        provision.value().is(details)
        provision.value().endpoint == 'pg.dev'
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

    def 'direct and interface declarations dispatch once with the same exact contract'() {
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

    def 'a repeated annotation on an override conflicts with its interface declaration even when the keys agree'() {
        when:
        prepareView(new RepeatedDatabaseView())

        then:
        def failure = thrown(PreparedProvisionFailure)
        failure.reason() == PreparedProvisionFailure.Reason.CONFLICTING_DECLARATIONS
        failure.declaration().key() == failure.conflicting().key()
        [failure.declaration().relationship(), failure.conflicting().relationship()].toSet() ==
            [DatabaseProvider.name + '#getDatabaseDetails', RepeatedDatabaseView.name + '#getDatabaseDetails'] as Set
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
        def failure = thrown(PreparedProvisionFailure)
        failure.reason() == PreparedProvisionFailure.Reason.CONFLICTING_DECLARATIONS
        failure.packageId() == 'example'
        [failure.declaration().relationship(), failure.conflicting().relationship()].toSet() ==
            [DatabaseProvider.name + '#getDatabaseDetails', OtherDatabaseProvider.name + '#getDatabaseDetails'] as Set
        [failure.declaration().key(), failure.conflicting().key()].toSet() ==
            [RunKey.forType(DatabaseDetails).name(), 'example/other-database'] as Set
    }

    def 'invalid Provides declarations report the authored member before invocation: #view.class.simpleName'() {
        when:
        prepareView(view)

        then:
        def failure = thrown(PreparedProvisionFailure)
        failure.reason() == reason
        failure.packageId() == 'example'
        failure.conflicting() == null
        failure.declaration().relationship() == view.class.name + '#database'
        failure.declaration().contract() == contract.name

        where:
        view                        | reason                                               | contract
        new PrivateGetterView()     | PreparedProvisionFailure.Reason.INVALID_METHOD       | DatabaseDetails
        new StaticGetterView()      | PreparedProvisionFailure.Reason.INVALID_METHOD       | DatabaseDetails
        new ParameterizedView()     | PreparedProvisionFailure.Reason.INVALID_METHOD       | DatabaseDetails
        new PrimitiveGetterView()   | PreparedProvisionFailure.Reason.INVALID_METHOD       | Integer.TYPE
        new ContradictoryTypeView() | PreparedProvisionFailure.Reason.INCOMPATIBLE_RETURN  | DatabaseDetails
    }

    def 'a failing Provides getter preserves the original authored runtime failure'() {
        given:
        def expected = new IllegalStateException('database unavailable')

        when:
        prepareView(new FailingDatabaseView(failure: expected))

        then:
        def failure = thrown(IllegalStateException)
        failure.is(expected)
    }

    def 'a class from another loader reports the rejected provision using the nominal contract'() {
        given:
        def exporting = new GroovyClassLoader(getClass().classLoader)
        def selected = new GroovyClassLoader(getClass().classLoader)
        def source = 'package isolated; class ProvisionContract {}'
        def exportedClass = exporting.parseClass(source)
        def selectedClass = selected.parseClass(source)
        assert exportedClass.name == selectedClass.name && !exportedClass.is(selectedClass)
        def view = { [new PreparedValues.Value(new RunKey('example/class', exportedClass),
            exportedClass.getConstructor().newInstance(), 'class-export')] } as PreparedValueProvider

        when:
        prepareView(view, selected)

        then:
        def failure = thrown(PreparedProvisionFailure)
        failure.reason() == PreparedProvisionFailure.Reason.WRONG_CLASS_IDENTITY
        failure.packageId() == 'example'
        failure.declaration() == new PreparedProvisionFailure.Declaration('example/class', selectedClass.name, 'class-export')

        cleanup:
        exporting.close()
        selected.close()
    }

    private def prepareView(Object view, ClassLoader loader = getClass().classLoader) {
        def environment = Platform.Create.With('test') {}
        JointPreparation.prepare({ metadata, application, selected, bindings -> view } as JointPreparer,
            new PackageMetadata('example', [:]), Source.Create.With { version '1' },
            environment, FactBindings.forPackage(environment, 'example', null), loader)
    }

    static final class ResolvedDatabase implements DatabaseDetails {
        String endpoint
    }

    record ExplicitProvisions(DatabaseDetails details) implements PreparedValueProvider {
        @Override List<PreparedValues.Value> providedValues() {
            [new PreparedValues.Value(new RunKey<DatabaseDetails>('records/primary', DatabaseDetails), details, 'primary')]
        }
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

        @Override
        ResolvedDatabase getDatabaseDetails() { ++reads; details }
    }

    static final class RepeatedDatabaseView implements DatabaseProvider {
        @Override @Provides
        DatabaseDetails getDatabaseDetails() { throw new AssertionError('conflict reached the getter') }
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

    static final class PrivateGetterView {
        @Provides private DatabaseDetails database() { throw new AssertionError('private getter was invoked') }
    }

    static final class StaticGetterView {
        @Provides static DatabaseDetails database() { throw new AssertionError('static getter was invoked') }
    }

    static final class ParameterizedView {
        @Provides DatabaseDetails database(String name) { throw new AssertionError('parameterized getter was invoked') }
    }

    static final class PrimitiveGetterView {
        @Provides int database() { throw new AssertionError('primitive getter was invoked') }
    }

    static final class ContradictoryTypeView {
        @Provides(type = DatabaseDetails)
        String database() { throw new AssertionError('incompatible getter was invoked') }
    }

    static final class FailingDatabaseView implements DatabaseProvider {
        RuntimeException failure

        @Override DatabaseDetails getDatabaseDetails() { throw failure }
    }

    static final class Preparer implements JointPreparer<Source, Platform> {
        @Override Object prepare(PackageMetadata metadata, Source application, Platform environment, FactBindings bindings) {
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
