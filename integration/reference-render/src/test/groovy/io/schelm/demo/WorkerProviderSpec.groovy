// SPDX-License-Identifier: Apache-2.0
package io.schelm.demo

import com.blackbuild.klum.ast.runtime.KlumObjectSupport
import io.schelm.api.Application
import io.schelm.api.DomainProvider
import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Field
import com.blackbuild.klum.ast.FieldType
import io.schelm.supplier.SupplierKafkaProjection
import io.schelm.worker.WorkerPackage
import io.schelm.api.Domain
import io.schelm.api.Kafka
import io.schelm.worker.WorkerApplicationAssembler
import io.schelm.worker.WorkerKafka
import io.schelm.worker.WorkerServices
import spock.lang.Specification

/** Consumes independently published Worker/API Schema JARs, never source substitution. */
class WorkerProviderSpec extends Specification {
    def 'Worker resource consumer honors child visibility and rejects #count exposed Kafka paths'() {
        given:
        def selected = ReferenceInputs.workerEnvironments(ReferenceInputs.sharedEnvironments()).environments.test
        def worker = ReferenceInputs.application('worker', selected)
        def app = RenderQueryApplication.Create.With {
            version '1'
            environment selected
            child {
                linked worker.services.messaging
                visible count > 0
                alias count > 1
            }
        }

        when:
        SupplierKafkaProjection.resolve(WorkerPackage.METADATA, selected, app)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message.contains('exactly one Kafka Domain')
        failure.message.contains("found ${app.getAllDomains(Kafka).keySet()}")
        app.getAllDomains(Kafka).size() == count

        where:
        count << [0, 2]
    }

    def 'nested Worker Domain preserves selected Facts and provenance in #stage'() {
        given:
        def shared = ReferenceInputs.sharedEnvironments()
        def selected = ReferenceInputs.workerEnvironments(shared).environments[stage]
        def application = WorkerApplicationAssembler.materialize(selected,
            ReferenceInputs.applicationSource('worker'))
        def messaging = application.services.messaging
        def support = KlumObjectSupport.of(messaging)
        def relationship = support.structure.owningRelationship.orElseThrow()
        String constructionPath = support.constructionPath
        String modelPath = support.modelPath

        when:
        Map<String, Kafka> domains = application.getAllDomains(Kafka)

        then:
        domains.keySet() == ['services/messaging'] as Set
        domains['services/messaging'].is(messaging)
        application.getAllDomains(WorkerKafka)['services/messaging'].is(messaging)
        application.getAllDomains(Domain).keySet() == ['workload', 'services/messaging'] as Set
        application.services.environment.is(selected)
        messaging.facts.is(selected.messaging)
        messaging.topicNaming.is(selected.messaging.topicNaming)
        messaging.resolveTopicNames(selected, 'order-worker') == [jobs: 'order-worker-jobs']
        relationship.declaringClass == WorkerServices
        relationship.name == 'messaging'
        support.structure.owningRelationship.orElseThrow() == relationship
        support.constructionPath == constructionPath
        support.modelPath == modelPath
        !selected.is(shared.environments[stage])

        where:
        stage << ['test', 'prod']
    }
}

/** Deliberately linked fixture: consumers must honor the child query, not its direct Cluster. */
@DSL
class RenderQueryProvider extends DomainProvider {
    @Field(FieldType.LINK) WorkerKafka linked
    boolean visible
    boolean alias
    @Override
    <T extends Domain> Map<String, T> getAllDomains(Class<T> type) {
        if (!visible || !type.isInstance(linked)) return [:]
        Map<String, T> result = [messaging: linked] as Map<String, T>
        if (alias) result['same-instance'] = (T) linked
        result
    }
}
@DSL
class RenderQueryApplication extends Application {
    @Field(FieldType.LINK) io.schelm.api.Environment environment
    RenderQueryProvider child
}
