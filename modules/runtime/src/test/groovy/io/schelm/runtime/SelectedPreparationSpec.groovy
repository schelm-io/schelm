// SPDX-License-Identifier: Apache-2.0
package io.schelm.runtime

import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Field
import com.blackbuild.klum.ast.FieldType
import com.blackbuild.klum.ast.runtime.KlumObjectSupport
import io.schelm.api.*
import io.schelm.binding.FromModel
import io.schelm.binding.Provides
import io.schelm.binding.Requires
import io.schelm.distribution.ProductDescriptor
import io.schelm.projection.Canvas
import io.schelm.projection.Contribute
import io.schelm.projection.Donor
import io.schelm.renderer.AppOpPreparer
import io.schelm.renderexec.RenderExecutor
import io.schelm.renderplan.*
import io.schelm.renderscript.GroovyScriptRenderer
import io.schelm.renderscript.TargetCatalog
import spock.lang.Issue
import spock.lang.See
import spock.lang.Specification
import spock.lang.Tag
import spock.lang.TempDir

import java.nio.file.Files
import java.nio.file.Path

class SelectedPreparationSpec extends Specification {
    @TempDir Path directory

    private static final String JAR = 'lib/example.jar'
    private static final PackageMetadata METADATA = new PackageMetadata('example', [:])

    def setup() { PlainOrders.constructions = 0; RecordsView.constructions.clear() }

    @Tag('documentary')
    @See('https://github.com/schelm-io/schelm/blob/main/docs/contracts/script-package-renderer.md#selected-preparation-views')
    @Issue('https://github.com/schelm-io/schelm/issues/124')
    def 'a plain view and two Supplier Canvas mounts receive the original Models and Facts before checked rendering'() {
        given:
        def orders = ordersModel()
        def operations = operationsModel()
        def selection = admit([
            view(PlainOrders), view(RecordsView, 'records', 'records'), view(RecordsView, 'archive', 'archive')
        ])
        def inspected = selection.resolve(orders, bindings(operations))

        expect:
        PlainOrders.constructions == 0
        RecordsView.constructions.empty
        inspected[1].arguments()[0].value().is(orders.records)
        inspected[1].arguments()[1].selection().modelSource() == KlumObjectSupport.of(orders.records).constructionPath
        inspected[2].arguments()[1].selection().modelSource() == KlumObjectSupport.of(orders.archive).constructionPath
        inspected[1].arguments()[1].selection().modelSource() != inspected[2].arguments()[1].selection().modelSource()

        when:
        def facts = selection.construct(orders, bindings(operations))
        def checked = AppOpPreparation.prepare(new RecordsPreparer(), METADATA, orders, operations, facts, getClass().classLoader)
        def rendered = []
        new RenderExecutor().execute(renderPlan(), [rendered: rendered], null, checked.values())

        then:
        PlainOrders.constructions == 1
        RecordsView.constructions == ['records', 'archive']
        facts.view(PlainOrders).model.is(orders)
        facts.view(PlainOrders).database.is(operations.main)
        facts.view(RecordsView, 'records').settings.is(orders.records)
        facts.view(RecordsView, 'records').database.is(operations.main)
        facts.view(RecordsView, 'archive').settings.is(orders.archive)
        facts.view(RecordsView, 'archive').database.is(operations.audit)
        facts.mount('records', 'records').view(RecordsView).is(facts.view(RecordsView, 'records'))
        rendered == [[databaseHost: 'primary.internal', auditHost: 'archive.internal']]
    }

    def 'a later missing requirement fails before any selected constructor, including an unread mount'() {
        given:
        def selection = admit([view(PlainOrders), view(RecordsView, 'archive', 'archive')])

        when:
        selection.construct(ordersModel('absent'), bindings(operationsModel()))

        then:
        def failure = thrown(FactSelectionFailure)
        failure.role == 'archive.database'
        failure.factName == 'absent'
        PlainOrders.constructions == 0
        RecordsView.constructions.empty
    }

    def 'assignment bypasses an unused selector, and never supplies a required original Model'() {
        given:
        def orders = PreparationOrders.Create.With { version '1' }
        def operations = operationsModel()
        def assignments = FactAssignments.Create.With('example') { roles 'archive.database': 'audit' }
        def plan = admit([view(PlainOrders), view(RecordsView, 'archive', 'archive')])

        when:
        plan.construct(orders, bindings(operations, assignments))

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message.contains("source 'archive': completed Model is missing")
        PlainOrders.constructions == 0

        when:
        def selectorOnly = admit([view(SelectorOnly, 'archive', 'archive')])
        def resolved = selectorOnly.resolve(orders, bindings(operations, assignments)).first().arguments().first().selection()
        def selected = selectorOnly.construct(orders, bindings(operations, assignments))
        selected.verifyAllAssignmentsClaimed()

        then:
        resolved.value().is(operations.audit)
        resolved.key() == null
        resolved.modelSource() == null
        resolved.assignmentMember() == '/roles/archive.database'
        selected.view(SelectorOnly, 'archive').database.is(operations.audit)

        when:
        selected.mount('archive', 'archive').require('database', 'archive', null, PostgresFacts, 'audit')

        then:
        thrown(FactSelectionFailure).reason == FactSelectionFailure.Reason.CONFLICT
    }

    def 'descriptor rejects #label'() {
        when:
        descriptor(rows, mode)

        then:
        thrown(IllegalArgumentException)

        where:
        label             | mode      | rows
        'duplicate mount' | 'joint'   | [view(PlainOrders), view(RecordsView)]
        'a source path'   | 'joint'   | [view(RecordsView, 'p', 'records.child')]
        'a bad mount'     | 'joint'   | [view(RecordsView, 'p.q', 'records')]
        'trivial views'   | 'trivial' | [view(PlainOrders)]
    }

    def 'admission rejects #label without evaluating Models or constructors'() {
        when:
        admit([selection], contract)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message.contains(advice)
        PlainOrders.constructions == 0
        RecordsView.constructions.empty

        where:
        label                  | selection                               | contract                  | advice
        'unmarked input'        | view(Unmarked)                          | PostgresFacts             | 'expected exactly one'
        'two markings'          | view(DoublyMarked)                      | PostgresFacts             | 'expected exactly one'
        'incompatible source'   | view(PlainOrders, 'p', 'records')       | PostgresFacts             | 'cannot accept admitted Model source'
        'a LINK'                | view(RecordsView, 'p', 'linked')        | PostgresFacts             | 'directly owned Schema member'
        'a derived getter'      | view(RecordsView, 'p', 'derived')       | PostgresFacts             | 'directly owned Schema member'
        'a collection'          | view(RecordsView, 'p', 'collection')    | PostgresFacts             | 'directly owned Schema member'
        'an unadmitted contract'| view(PlainOrders)                       | KafkaFacts                | 'requires an admitted exact contract'
        'the wrong owner JAR'   | view(PlainOrders) + [jar: 'lib/bad.jar'] | PostgresFacts             | 'preparation.views.jar member'
    }

    private static Map view(Class<?> type, String mount = null, String source = null) {
        [type: type.name, jar: JAR] + (mount ? [mount: mount] : [:]) + (source ? [sourceMember: source] : [:])
    }

    private static ProductDescriptor descriptor(List<Map> views, String mode = 'joint') {
        def preparation = [mode: mode, views: views] + (mode == 'joint' ? [type: RecordsPreparer.name, jar: JAR] : [:])
        ProductDescriptor.fromStruct([
            format: '2', representation: 'compiled', runtime: '2', kind: 'application', id: 'example', version: '1',
            jars: [JAR, 'lib/bad.jar'], roots: [application: [type: PreparationOrders.name, jar: JAR]],
            renderer: [type: 'example.Renderer', jar: JAR], preparation: preparation
        ], 'selected preparation')
    }

    private SelectedPreparation admit(List<Map> views, Class<?> contract = PostgresFacts) {
        Path ownClasses = Path.of(PreparationOrders.protectionDomain.codeSource.location.toURI())
        SelectedPreparation.admit(descriptor(views), { String member -> member == JAR ? ownClasses : directory.resolve('bad.jar') },
            PreparationOrders, getClass().classLoader, { Class<?> type -> type == contract })
    }

    private static PreparationOrders ordersModel(String archiveKey = 'audit') {
        PreparationOrders.Create.With {
            version '1'
            records { label 'records'; databaseKey 'main' }
            archive { label 'archive'; databaseKey archiveKey }
        }
    }

    private static PreparationOperations operationsModel() {
        PreparationOperations.Create.With('test') {
            main { host 'primary.internal' }
            audit { host 'archive.internal' }
        }
    }

    private static FactBindings bindings(Environment operations, FactAssignments assignments = null) {
        FactBindings.forPackage(operations, METADATA.id, assignments)
    }

    private PreparedPlan renderPlan() {
        def source = new InputRoot('selected', directory)
        Files.writeString(directory.resolve('records.render.groovy'), '''
            import io.schelm.api.PostgresFacts
            import io.schelm.binding.Requires

            @Requires('example/database') PostgresFacts database
            @Requires('example/audit') PostgresFacts audit
            rendered << [databaseHost: database.host, auditHost: audit.host]
        ''')
        def renderer = new GroovyScriptRenderer(getClass().classLoader, new TargetCatalog([]), [])
        def registration = new RendererCatalog.Registration('script', ['.render.groovy'], renderer)
        new RenderPlanner(new RendererCatalog([registration])).plan([new SourceSelection(source, 'records.render.groovy')]).prepare()
    }
}

@DSL class PreparationOrders extends Application {
    RecordsSettings records
    RecordsSettings archive
    @Field(FieldType.LINK) RecordsSettings linked
    List<RecordsSettings> collection

    RecordsSettings getDerived() { records }
}

@DSL class RecordsSettings { String label; String databaseKey }

@DSL class PreparationOperations extends Environment { PostgresFacts main; PostgresFacts audit }

final class PlainOrders {
    static int constructions
    final PreparationOrders model
    final PostgresFacts database

    PlainOrders(@FromModel PreparationOrders model, @Requires('main') PostgresFacts database) {
        this.model = model
        this.database = database
        constructions++
    }
}

@Canvas final class RecordsView {
    static final List<String> constructions = []
    @Donor @FromModel RecordsSettings settings
    @Donor @Requires(from = 'databaseKey') PostgresFacts database

    @Contribute private void recordConstruction() { constructions << settings.label }
}

final class SelectorOnly {
    final PostgresFacts database
    SelectorOnly(@Requires(from = 'databaseKey') PostgresFacts database) { this.database = database }
}

final class Unmarked { Unmarked(PostgresFacts database) {} }
final class DoublyMarked { DoublyMarked(@FromModel @Requires PreparationOrders model) {} }

final class RecordsPreparer implements AppOpPreparer<PreparationOrders, PreparationOperations> {
    CheckedRecords prepare(PackageMetadata metadata, PreparationOrders orders, PreparationOperations operations, FactBindings bindings) {
        def plain = bindings.view(PlainOrders)
        def archive = bindings.view(RecordsView, 'archive')
        assert plain.is(bindings.view(PlainOrders))
        if (plain.database.is(archive.database)) throw new IllegalArgumentException('Archive and orders need distinct endpoints')
        new CheckedRecords(plain.database, archive.database)
    }
}

final class CheckedRecords {
    private final PostgresFacts database
    private final PostgresFacts audit

    CheckedRecords(PostgresFacts database, PostgresFacts audit) { this.database = database; this.audit = audit }

    @Provides('example/database') PostgresFacts getDatabase() { database }
    @Provides('example/audit') PostgresFacts getAudit() { audit }
}
