// SPDX-License-Identifier: Apache-2.0
package io.schelm.supplier

import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Field
import com.blackbuild.klum.ast.FieldType
import io.schelm.api.GenericTopic
import io.schelm.api.Kafka
import io.schelm.api.KafkaFacts
import io.schelm.api.KafkaTopic
import io.schelm.api.KafkaTopicAccess
import io.schelm.api.PackageMetadata
import io.schelm.renderer.KafkaRenderContext
import io.schelm.renderer.KafkaTopicAdmission
import spock.lang.Specification

class ProjectionSpec extends Specification {
    def 'projection connects names resource identities and exact ACL operations without changing source Models'() {
        given:
        def selected = AuthorModels.environment()
        def application = AuthorModels.application()
        def domain = application.messaging
        def topic = domain.deadLetter
        when:
        def projected = AuthorModels.prepare(application, selected).view().messaging
        def topics = projected.managedTopics.rows
        def user = projected.user
        then:
        projected.names == [deadLetter: 'events.DLT']
        topics*.topicName == ['events.DLT']
        topics*.resourceName == ['events.dlt']
        topics*.partitions == [1]
        user.resourceName == 'neutral-test-kafka'
        user.authenticationType == 'scram-sha-512'
        user.acls.collect { [it.resourceType, it.resourceName, it.patternType, it.operations, it.host] } ==
            [['topic', 'events.DLT', 'literal', ['Write', 'Describe'], '*']]
        !application.hasProperty('environment')
        application.messaging.is(domain)
        domain.deadLetter.is(topic)
        projected.facts.is(selected.messaging)
        topic.partitions == 1
        selected.messaging.clusterName == 'neutral'
    }

    def 'the generated view retains exact donors and the batch snapshots its membership'() {
        given:
        def selected = AuthorModels.environment()
        def topic = AuthorModels.application().messaging.deadLetter
        def facts = selected.messaging
        def context = new KafkaRenderContext('neutral', 'test')
        def names = new ResolvedKafkaTopicNames('events.dlt', 'events.DLT')
        def view = new ManagedKafkaTopic(topic, facts, context, names)
        def rows = [view]
        def batch = new KafkaTopicBatch(rows)

        when:
        rows.clear()

        then:
        view.topic.is(topic) && view.facts.is(facts) && view.context.is(context) && view.names.is(names)
        view.labels.is(context.labels) && view.annotations.is(context.annotations)
        batch.rows[0].is(view)

        when:
        batch.rows.clear()

        then:
        thrown(UnsupportedOperationException)
    }

    def 'metadata snapshots retain order and required cluster precedence'() {
        given:
        Map<String, String> labels = [team: 'common', 'strimzi.io/cluster': 'common']
        Map<String, String> annotations = [source: 'common', lifecycle: 'keep']
        Map<String, String> specificLabels = [team: 'specific', 'strimzi.io/cluster': 'specific', app: 'client']
        Map<String, String> specificAnnotations = [source: 'specific', owner: 'operator']
        def snapshot = new KafkaResourceMetadata(labels, annotations, 'required', specificLabels, specificAnnotations)

        when:
        [labels, annotations, specificLabels, specificAnnotations].each { it.clear() }

        then:
        snapshot.labels == [team: 'specific', 'strimzi.io/cluster': 'required', app: 'client']
        snapshot.labels.keySet().toList() == ['team', 'strimzi.io/cluster', 'app']
        snapshot.annotations == [source: 'specific', lifecycle: 'keep', owner: 'operator']
        snapshot.annotations.keySet().toList() == ['source', 'lifecycle', 'owner']

        when:
        snapshot.labels.clear()
        then:
        thrown(UnsupportedOperationException)

        when:
        snapshot.annotations.clear()
        then:
        thrown(UnsupportedOperationException)
    }

    def 'an invalid first view fails before a later alias is checked'() {
        given:
        def selectedFacts = AuthorModels.environment().messaging
        def topic = GenericTopic.Create.With { partitions 2; access KafkaTopicAccess.WRITE }
        def domain = SupplierAliasedKafka.Create.With { original topic; alias topic }
        def context = new KafkaRenderContext('neutral', 'test', [original: 'first', alias: 'INVALID'])

        when:
        KafkaTopicAdmission.map(domain, selectedFacts, [original: 'Shared', alias: 'Shared'], context) {
            String resource, String physical, KafkaTopic original, KafkaFacts supplied, KafkaRenderContext selected ->
                assert resource == 'first' && original.is(topic) && supplied.is(selectedFacts) && selected.is(context)
                def view = new ManagedKafkaTopic(original, supplied, selected, new ResolvedKafkaTopicNames('', physical))
                view.validateRenderInputs()
                view
        }

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'resourceName must not be blank'
    }

    def 'one completed Application can use two independently prepared Environments'() {
        given:
        def application = AuthorModels.application()
        def first = AuthorModels.environment()
        def second = AuthorModels.environment()

        expect:
        def a = AuthorModels.prepare(application, first).view().messaging
        def b = AuthorModels.prepare(application, second).view().messaging
        a.domain.is(application.messaging) && b.domain.is(application.messaging)
        a.facts.is(first.messaging) && b.facts.is(second.messaging)
        !a.facts.is(b.facts)
        a.topics.deadLetter.is(b.topics.deadLetter)
    }

}

@DSL
class SupplierAliasedKafka extends Kafka {
    @Field(FieldType.LINK) GenericTopic original
    @Field(FieldType.LINK) GenericTopic alias
}
