// SPDX-License-Identifier: Apache-2.0
package io.schelm.api

import com.blackbuild.klum.ast.runtime.validation.KlumValidationException
import spock.lang.Specification

class PortableConstraintsSpec extends Specification {
    def 'percentage endpoints #value are valid and omitted percentages remain optional'() {
        expect:
        JvmRuntimePolicy.Create.With(initialRamPercentage: value, maxRamPercentage: value).initialRamPercentage == value
        JvmRuntimePolicy.Create.One().maxRamPercentage == null

        where:
        value << [0, 100]
    }

    def 'out-of-range #field percentage #value fails completed validation'() {
        when:
        JvmRuntimePolicy.Create.With([(field): value])

        then:
        KlumValidationException failure = thrown()
        failure.message.contains(field)

        where:
        field                  | value
        'initialRamPercentage' | -1
        'initialRamPercentage' | 101
        'maxRamPercentage'     | -1
        'maxRamPercentage'     | 101
    }

    def 'Kafka partition count #value remains positive and required'() {
        when:
        WriteOnlyTopic.Create.With(partitions: value)

        then:
        thrown(KlumValidationException)

        where:
        value << [null, 0, -1]
    }

    def 'optional Kafka identity #value keeps its previous null and Unicode whitespace semantics'() {
        expect:
        KafkaDeploymentInput.Create.With([userName: value, consumerGroupName: value], 'client').userName == value

        where:
        value << [null, 'client', '\nclient\n', '\u00a0', '\u200b']
    }

    def 'blank Kafka identity #value is rejected by Bean Validation'() {
        when:
        KafkaDeploymentInput.Create.With([userName: value, consumerGroupName: value], 'client')

        then:
        KlumValidationException failure = thrown()
        failure.message.contains('userName must not be blank')
        failure.message.contains('consumerGroupName must not be blank')

        where:
        value << ['', ' ', '\t\n', '\u2002', '\u3000']
    }
}
