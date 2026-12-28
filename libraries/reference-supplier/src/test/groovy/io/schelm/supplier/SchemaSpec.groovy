// SPDX-License-Identifier: Apache-2.0
package io.schelm.supplier

import com.blackbuild.klum.ast.runtime.validation.KlumValidationException
import com.blackbuild.klum.ast.runtime.KlumModelException
import io.schelm.api.*
import spock.lang.*

class SchemaSpec extends Specification {
    def 'ordinary Builder completes independently and preparation retains immutable source identities'() {
        given:
        def selected = AuthorModels.environment()
        def application = AuthorModels.application()
        expect:
        !application.hasProperty('environment')
        AuthorModels.prepare(application, selected).view().messaging.facts.is(selected.messaging)
        application.messaging.topicNaming == null
        AuthorModels.prepare(application, selected).view().messaging.names == [deadLetter: 'events.DLT']
        application.messaging.deadLetter.partitions == 1
        application.messaging.deadLetter.management == KafkaTopicManagement.MANAGED
        application.messaging.deadLetter.pattern == KafkaTopicPattern.LITERAL
        application.messaging.deadLetter.effectiveAccess == KafkaTopicAccess.WRITE
        application.config == [:]
        application.optionalOutput == null
        when:
        application.version = 'changed'
        then:
        thrown(ReadOnlyPropertyException)
        when:
        selected.messaging.clusterName = 'changed'
        then:
        thrown(ReadOnlyPropertyException)
    }

    def 'FromStruct distinguishes absent nullable child from explicitly disabled or empty values'() {
        given:
        def selected = AuthorModels.environment()
        when:
        def application = NeutralApplication.Create.FromStruct(input, 'neutral-map')
        then:
        !application.hasProperty('environment')
        application.optionalOutput?.enabled == enabled
        application.optionalOutput?.value == value
        application.config == [:]
        where:
        input                                                    | enabled | value
        [version: '1']                                           | null    | null
        [version: '1', config: [:]]                               | null    | null
        [version: '1', optionalOutput: [:]]                       | false   | null
        [version: '1', optionalOutput: [enabled: false, value: '']]| false   | ''
    }

    def 'direct Builder permits an explicit null optional scalar without enabling output'() {
        expect:
        SupplierOptionalOutput.Create.With(enabled: false, value: null) {}.value == null
    }

    def 'zero is retained by a valid public policy Schema rather than Groovy truth defaulting'() {
        expect:
        JvmRuntimePolicy.Create.FromStruct([initialRamPercentage: 0, maxRamPercentage: 0]).initialRamPercentage == 0
        JvmRuntimePolicy.Create.With {}.initialRamPercentage == null
    }

    def 'invalid Model reports public authored rule facts for nonpositive partitions'() {
        when:
        WriteOnlyTopic.Create.FromStruct([partitions: 0], 'invalid-topic')
        then:
        def failure = thrown(KlumValidationException)
        failure.validationResults*.issues.flatten().any {
            it.member == 'partitions' && it.message == 'partitions must be positive'
        }
    }

    def 'exact external enum tokens are case sensitive'() {
        expect:
        GenericTopic.Create.FromStruct([management: 'EXTERNAL', pattern: 'PREFIX', access: 'READ']).management == KafkaTopicManagement.EXTERNAL
        when:
        GenericTopic.Create.FromStruct([management: 'external', pattern: 'PREFIX', access: 'READ'])
        then:
        def failure = thrown(KlumModelException)
        failure.message.contains('expected exact structured enum token')
    }
}
