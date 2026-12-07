// SPDX-License-Identifier: Apache-2.0
package io.schelm.supplier

import io.schelm.api.PackageMetadata
import io.schelm.renderer.KafkaRenderContext
import io.schelm.renderer.StrimziKafkaTopic
import spock.lang.Specification

class ProjectionSpec extends Specification {
    def 'projection connects names resource identities and exact ACL operations without changing source Models'() {
        given:
        def selected = AuthorModels.environment()
        def application = AuthorModels.application(selected)
        def domain = application.messaging
        def topic = domain.deadLetter
        when:
        Map projected = SupplierKafkaProjection.resolve(new PackageMetadata('neutral', [:]), selected, application)
        then:
        projected.names == [deadLetter: 'events.DLT']
        projected.topics*.topicName == ['events.DLT']
        projected.topics*.resourceName == ['events.dlt']
        projected.topics*.partitions == [1]
        projected.user.resourceName == 'neutral-test-kafka'
        projected.user.authenticationType == 'scram-sha-512'
        projected.user.acls.collect { [it.resourceType, it.resourceName, it.patternType, it.operations, it.host] } ==
            [['topic', 'events.DLT', 'literal', ['Write', 'Describe'], '*']]
        application.environment.is(selected)
        application.messaging.is(domain)
        domain.deadLetter.is(topic)
        domain.facts.is(selected.messaging)
        topic.partitions == 1
        selected.messaging.clusterName == 'neutral'
    }

    def 'the generated constructor takes the original donors and the target owns metadata snapshots'() {
        given:
        def selected = AuthorModels.environment()
        def topic = AuthorModels.application(selected).messaging.deadLetter
        def facts = selected.messaging
        def context = new KafkaRenderContext('neutral', 'test', [:], null, null, null, null,
            ['strimzi.io/cluster': 'override', team: 'ops'], [source: 'deployment'])

        when:
        def values = new ManagedKafkaTopic(topic, facts, context)
        def target = ManagedKafkaTopic.create('events.dlt', 'events.DLT', topic, facts, context)

        then:
        values.topic.is(topic) && values.facts.is(facts) && values.context.is(context)
        values.labels.is(context.labels) && values.annotations.is(context.annotations)
        target.class.is(StrimziKafkaTopic)
        target.labels == context.labels && !target.labels.is(context.labels)
        target.annotations == context.annotations && !target.annotations.is(context.annotations)
        target.resourceLabels == ['strimzi.io/cluster': 'neutral', team: 'ops']
        target.resourceLabels.keySet().toList() == ['strimzi.io/cluster', 'team']
        target.replicas == 1
        target.config.isEmpty()

        when:
        target.labels['team'] = 'another'
        then:
        thrown(UnsupportedOperationException)

        when:
        target.annotations['source'] = 'another'
        then:
        thrown(UnsupportedOperationException)

        when:
        target.config['cleanup.policy'] = 'compact'
        then:
        thrown(UnsupportedOperationException)
    }

    def 'a different same-valued Environment cannot replace the selected identity'() {
        when:
        SupplierKafkaProjection.resolve(new PackageMetadata('neutral', [:]), AuthorModels.environment(), AuthorModels.application())
        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Application must use the selected Environment'
    }
}
