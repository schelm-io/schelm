// SPDX-License-Identifier: Apache-2.0
package io.schelm.supplier

import io.schelm.renderexec.RenderExecutionException
import io.schelm.artifact.*
import io.schelm.testing.YamlDocuments
import spock.lang.*
import java.nio.file.*

class RenderSpec extends Specification {
    @TempDir Path temporary

    def 'original entries render all ordered documents with structural config Topic and ACL relationships'() {
        given:
        def selected = AuthorModels.environment()
        def application = AuthorModels.application(selected, [config: [MESSAGE: 'false', COUNT: '0', EMPTY: '', LINES: 'first\n---\nlast']])
        def topic = application.messaging.deadLetter
        def prepared = RenderFixture.prepare()
        when:
        def snapshot = RenderFixture.render(prepared, application)
        def documents = parseDocuments(snapshot)
        then:
        documents*.kind == ['ConfigMap', 'KafkaTopic', 'KafkaUser']
        def config = YamlDocuments.resource(documents, 'v1', 'ConfigMap', 'neutral-runtime')
        def managed = YamlDocuments.resource(documents, 'kafka.strimzi.io/v1', 'KafkaTopic', 'events.dlt')
        def user = YamlDocuments.resource(documents, 'kafka.strimzi.io/v1', 'KafkaUser', 'neutral-test-kafka')
        config.data == [MESSAGE: 'false', COUNT: '0', EMPTY: '', LINES: 'first\n---\nlast', PLATFORM_ZONE: 'west', DEAD_LETTER_TOPIC: 'events.DLT']
        config.data.values().every { it instanceof String }
        managed.spec == [topicName: config.data.DEAD_LETTER_TOPIC, partitions: 1, replicas: 1]
        managed.spec.partitions instanceof Integer
        managed.metadata.labels['strimzi.io/cluster'] == 'neutral'
        user.metadata.labels['strimzi.io/cluster'] == 'neutral'
        user.spec.authentication == [type: 'scram-sha-512']
        user.spec.authorization == [type: 'simple', acls: [[
            resource: [type: 'topic', name: managed.spec.topicName, patternType: 'literal'],
            operations: ['Write', 'Describe'], host: '*']]]
        // Determinism of this Supplier: same prepared classes, fresh entry Scripts/Bindings each run.
        parseDocuments(RenderFixture.render(prepared, application)) == documents
        RenderFixture.render(prepared, application).artifacts()*.content() == snapshot.artifacts()*.content()
        application.environment.is(selected)
        application.messaging.deadLetter.is(topic)
        application.messaging.facts.is(selected.messaging)
        application.config.MESSAGE == 'false'
        topic.partitions == 1
    }

    def 'disabled optional integration accepts missing or empty value; enabled valid adds the fourth document'() {
        given:
        def application = AuthorModels.application(AuthorModels.environment(), [optionalOutput: values])
        when:
        def documents = parseDocuments(RenderFixture.render(RenderFixture.prepare(), application))
        then:
        documents*.kind == kinds
        if (values.enabled) assert YamlDocuments.resource(documents, 'v1', 'ConfigMap', 'neutral-optional').data == [OPTIONAL_VALUE: 'extra']
        where:
        values                            | kinds
        [enabled: false]                  | ['ConfigMap', 'KafkaTopic', 'KafkaUser']
        [enabled: false, value: '']        | ['ConfigMap', 'KafkaTopic', 'KafkaUser']
        [enabled: true, value: 'extra']    | ['ConfigMap', 'KafkaTopic', 'KafkaUser', 'ConfigMap']
    }

    def 'enabled invalid optional integration releases no partial successful snapshot: #value'() {
        given:
        def application = AuthorModels.application(AuthorModels.environment(), [optionalOutput: [enabled: true, value: value]])
        def prepared = RenderFixture.prepare()
        def snapshot = null
        when:
        snapshot = RenderFixture.render(prepared, application)
        then:
        def failure = thrown(RenderExecutionException)
        snapshot == null
        failure.phase() == RenderExecutionException.Phase.SCRIPT
        failure.source().relativePath() == '20-options.render.groovy'
        failure.cause instanceof IllegalArgumentException
        failure.cause.message == 'Enabled Supplier optional output requires value'
        where:
        value << [null, '', ' ']
    }

    def 'conditional typed render emits a ConfigMap through a statically compiled call'() {
        given:
        Path original = Path.of(System.getProperty('schelm.renderSources'))
        (RenderFixture.ENTRIES + 'SupplierRender.groovy').each { Files.copy(original.resolve(it), temporary.resolve(it)) }
        Files.writeString(temporary.resolve('20-options.render.groovy'), '''
import groovy.transform.CompileStatic
import io.schelm.manifests.kubernetes.configuration.ConfigMap

@CompileStatic
Map<String, String> renderOptional(Map<String, String> extraSettings, Closure<?> body) {
    renderIf(extraSettings, ConfigMap, body)?.getData()
}

assert renderOptional([:]) { throw new AssertionError('Skipped body ran') } == null
Map<String, String> extraSettings = [MESSAGE: 'extra']
assert renderOptional(extraSettings) {
    apiVersion 'v1'
    kind 'ConfigMap'
    metadata { name 'optional-settings' }
    data(extraSettings)
} == extraSettings
''')

        when:
        def documents = parseDocuments(RenderFixture.render(RenderFixture.prepare(temporary), AuthorModels.application()))

        then:
        documents*.kind == ['ConfigMap', 'KafkaTopic', 'KafkaUser', 'ConfigMap']
        YamlDocuments.resource(documents, 'v1', 'ConfigMap', 'optional-settings').data == [MESSAGE: 'extra']
    }

    def 'fresh preparation observes an original helper edit without validation-only classes'() {
        given:
        Path original = Path.of(System.getProperty('schelm.renderSources'))
        (RenderFixture.ENTRIES + 'SupplierRender.groovy').each { Files.copy(original.resolve(it), temporary.resolve(it)) }
        def application = AuthorModels.application()
        assert getClass().classLoader.getResource('supplier/render/SupplierRender.class') == null
        def before = RenderFixture.prepare(temporary)
        Path helper = temporary.resolve('SupplierRender.groovy')
        Files.writeString(helper, Files.readString(helper).replace('data entries', "data(entries + [SOURCE_EDIT: 'observed'])"))
        when:
        def oldDocuments = parseDocuments(RenderFixture.render(before, application))
        def edited = parseDocuments(RenderFixture.render(RenderFixture.prepare(temporary), application))
        then:
        !YamlDocuments.resource(oldDocuments, 'v1', 'ConfigMap', 'neutral-runtime').data.containsKey('SOURCE_EDIT')
        YamlDocuments.resource(edited, 'v1', 'ConfigMap', 'neutral-runtime').data.SOURCE_EDIT == 'observed'
    }

    def 'resource identity assertions reject missing and ambiguous selections'() {
        given:
        def documents = parseDocuments(RenderFixture.render(RenderFixture.prepare(), AuthorModels.application()))
        when:
        YamlDocuments.resource(documents, 'v1', 'ConfigMap', 'missing')
        then:
        thrown(IllegalArgumentException)
        when:
        YamlDocuments.resource(documents + documents, 'v1', 'ConfigMap', 'neutral-runtime')
        then:
        thrown(IllegalArgumentException)
    }
    def 'prepared entries have independent namespaces and fresh Scripts and Bindings on repeated execution'() {
        given:
        Path original = Path.of(System.getProperty('schelm.renderSources'))
        (RenderFixture.ENTRIES + 'SupplierRender.groovy').each { Files.copy(original.resolve(it), temporary.resolve(it)) }
        RenderFixture.ENTRIES.each { entry ->
            Path source = temporary.resolve(entry)
            Files.writeString(source, '''
@groovy.transform.Field int executions = 0
assert ++executions == 1
assert !binding.hasVariable('entryOnly')
binding.setVariable('entryOnly', 'local')
class EntryNamespace { }
''' + Files.readString(source))
        }
        def prepared = RenderFixture.prepare(temporary)
        def application = AuthorModels.application()
        when:
        def first = RenderFixture.render(prepared, application)
        def second = RenderFixture.render(prepared, application)
        then:
        first.artifacts()*.content() == second.artifacts()*.content()
        parseDocuments(first)*.kind == ['ConfigMap', 'KafkaTopic', 'KafkaUser']
    }

    def 'production finalization rejects duplicate resources emitted by original entries'() {
        given:
        Path original = Path.of(System.getProperty('schelm.renderSources'))
        (RenderFixture.ENTRIES + 'SupplierRender.groovy').each { Files.copy(original.resolve(it), temporary.resolve(it)) }
        def application = AuthorModels.application()
        // Positive control traverses the same registered factories, backend and required check.
        def accepted = RenderFixture.render(RenderFixture.prepare(temporary), application)
        assert parseDocuments(accepted)*.kind == ['ConfigMap', 'KafkaTopic', 'KafkaUser']
        Path second = temporary.resolve('20-options.render.groovy')
        Files.writeString(second, Files.readString(second) + '''
render(io.schelm.manifests.kubernetes.configuration.ConfigMap) {
    apiVersion 'v1'; kind 'ConfigMap'
    metadata { name 'neutral-runtime' }
    data([DUPLICATE: 'emitted'])
}
''')
        def snapshot = null
        when:
        snapshot = RenderFixture.render(RenderFixture.prepare(temporary), application)
        then:
        def failure = thrown(ArtifactChecks.CheckFailure)
        snapshot == null
        def duplicate = failure.report().findings().find { it.code() == 'DUPLICATE_RESOURCE' }
        duplicate != null
        duplicate.status() == ArtifactChecks.Status.VIOLATION
        duplicate.locations()*.path() == ['application.yaml', 'application.yaml']
        duplicate.locations()*.documentPosition() == [0, 3]
        duplicate.locations().every { !it.origins().empty }
    }

    private static List<Map> parseDocuments(ArtifactSnapshot snapshot) {
        assert snapshot.artifacts()*.path() == ['application.yaml']
        YamlDocuments.documents(YamlDocuments.artifact(snapshot, 'application.yaml'))
    }

}
