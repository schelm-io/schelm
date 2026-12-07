// SPDX-License-Identifier: Apache-2.0
package io.schelm.supplier

import com.blackbuild.klum.ast.*
import com.blackbuild.klum.ast.runtime.validation.KlumValidationException
import io.schelm.renderer.StrimziKafkaUser
import spock.lang.Specification

class SupplierRenderInputSpec extends Specification {
    def 'explicit false and empty config are valid without Kafka dependencies'() {
        when:
        def input = SupplierRenderInput.Create.With {
            configMapName 'runtime'
            configEntries = [:]
            kafkaEnabled false
        }
        then:
        input.configEntries == [:]
        input.topics == null
        input.user == null
        input.kafkaEnabled == false
    }

    def 'missing or null is not a valid empty collection or explicit Boolean: #values'() {
        when:
        SupplierRenderInput.Create.With {
            def builder = delegate
            values.each { name, value -> builder."$name" = value }
        }
        then:
        KlumValidationException failure = thrown()
        failure.message.contains(diagnostic)
        where:
        values                                                                   | diagnostic
        [configEntries: [:], kafkaEnabled: false]                                  | 'configMapName'
        [configMapName: null, configEntries: [:], kafkaEnabled: false]              | 'configMapName'
        [configMapName: ' ', configEntries: [:], kafkaEnabled: false]               | 'configMapName'
        [configMapName: 'runtime', kafkaEnabled: false]                             | 'configEntries'
        [configMapName: 'runtime', configEntries: null, kafkaEnabled: false]        | 'configEntries'
        [configMapName: 'runtime', configEntries: [:]]                              | 'explicitly enable or disable'
        [configMapName: 'runtime', configEntries: [:], kafkaEnabled: null]          | 'explicitly enable or disable'
        [configMapName: 'runtime', configEntries: [:], kafkaEnabled: true]          | 'resolved topics and user'
        [configMapName: 'runtime', configEntries: [:], kafkaEnabled: true,
         topics: [], user: null]                                                   | 'resolved topics and user'
        [configMapName: 'runtime', configEntries: [:], kafkaEnabled: true,
         topics: null, user: user()]                                               | 'resolved topics and user'
    }

    def 'enabled Kafka can deliberately have no managed Topics and still render its User'() {
        given:
        def resolvedUser = user()
        when:
        def input = SupplierRenderInput.Create.With {
            configMapName 'runtime'
            configEntries = [:]
            kafkaEnabled true
            topics = []
            user resolvedUser
        }
        then:
        input.topics == []
        input.user.is(resolvedUser)
    }

    def 'owned containers freeze and resolved values retain identity'() {
        given:
        Map<String, String> entries = [value: 'original']
        def topic = [getResourceName: { 'topic' }, getTopicName: { 'physical' }, getClusterName: { 'cluster' },
            getPartitions: { 1 }, getReplicas: { 1 }, getLabels: { [:] }, getAnnotations: { [:] }] as KafkaTopicView
        List<KafkaTopicView> resolved = [topic]
        def resolvedUser = user()
        def input = SupplierRenderInput.Create.With {
            configMapName 'runtime'
            configEntries = entries
            kafkaEnabled true
            topics = resolved
            user resolvedUser
        }
        when:
        entries.value = 'changed'
        resolved.clear()
        then:
        input.configEntries == [value: 'original']
        input.topics.size() == 1
        input.topics.first().is(topic)
        input.user.is(resolvedUser)
        when:
        input.configEntries.value = 'mutated'
        then:
        thrown(UnsupportedOperationException)
        when:
        input.topics.clear()
        then:
        thrown(UnsupportedOperationException)
        when:
        input.kafkaEnabled = false
        then:
        thrown(ReadOnlyPropertyException)
        input.configEntries == [value: 'original']
        input.topics.first().is(topic)
    }

    def 'explicit empty nullable containers remain present after direct construction'() {
        when:
        def empty = NullableContainers.Create.With { entries = [:]; values = [] }
        then:
        empty.entries == [:]
        empty.values == []
    }

    def 'ordinary LINK borrows a completed Model without ownership changes copying or rerunning defaults'() {
        given:
        def source = BorrowedRoot.Create.With { child { value 'original' } }
        def originalChild = source.child
        def holder = BorrowingProbe.Create.With { sourceModel source }
        when:
        def copy = BorrowingProbe.Create.With(copyFrom: holder) {}
        then:
        holder.sourceModel.is(source)
        copy.sourceModel.is(source)
        source.child.is(originalChild)
        source.child.owner.is(source)
        source.child.value == 'original'
        source.defaultRuns == 1
        when:
        source.child.value = 'changed'
        then:
        thrown(ReadOnlyPropertyException)
    }

    private static StrimziKafkaUser user() { new StrimziKafkaUser('client', 'cluster', 'tls') }
}

// Neutral public-API counterprobe. The production input needs no Application/Environment graph.
@DSL class BorrowingProbe {
    @Field(FieldType.LINK) BorrowedRoot sourceModel
}
@DSL class BorrowedRoot {
    BorrowedChild child
    int defaultRuns
    @Default void countDefaults() { defaultRuns++ }
}
@DSL class BorrowedChild {
    @Owner BorrowedRoot owner
    String value
}
