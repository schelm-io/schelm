// SPDX-License-Identifier: Apache-2.0
package io.schelm.supplier

import io.schelm.api.PackageMetadata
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

    def 'a different same-valued Environment cannot replace the selected identity'() {
        when:
        SupplierKafkaProjection.resolve(new PackageMetadata('neutral', [:]), AuthorModels.environment(), AuthorModels.application())
        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Application must use the selected Environment'
    }
}
