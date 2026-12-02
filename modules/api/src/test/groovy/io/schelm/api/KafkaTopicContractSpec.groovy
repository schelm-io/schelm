// SPDX-License-Identifier: Apache-2.0
package io.schelm.api

import com.blackbuild.klum.ast.DSL
import spock.lang.Specification

class KafkaTopicContractSpec extends Specification {
    def 'direction types preserve inherited semantics independently of responsibility and pattern'() {
        expect:
        ContractRead.Create.With { management KafkaTopicManagement.EXTERNAL; pattern KafkaTopicPattern.PREFIX }.effectiveAccess == KafkaTopicAccess.READ
        WriteOnlyTopic.Create.With { partitions 2 }.effectiveAccess == KafkaTopicAccess.WRITE
        ReadWriteTopic.Create.With { management KafkaTopicManagement.EXTERNAL }.effectiveAccess == KafkaTopicAccess.READ_WRITE
        GenericTopic.Create.With { management KafkaTopicManagement.EXTERNAL }.effectiveAccess == null
        GenericTopic.Create.FromStruct([management: 'EXTERNAL', access: 'READ_WRITE']).effectiveAccess == KafkaTopicAccess.READ_WRITE
    }

    def 'invalid semantic combinations fail completed-model construction for DSL and Struct'() {
        when:
        type.Create.FromStruct(input)

        then:
        Exception error = thrown()
        error.message.contains(message)

        where:
        type           | input                                                                       | message
        GenericTopic   | [:]                                                                         | 'managed Kafka topics require partitions'
        GenericTopic   | [management: 'MANAGED', pattern: 'PREFIX', partitions: 2]                     | 'managed Kafka topics require LITERAL'
        GenericTopic   | [management: 'EXTERNAL', pattern: 'PREFIX', partitions: 2]                    | 'PREFIX selectors cannot declare partitions'
        ReadOnlyTopic  | [management: 'EXTERNAL', access: 'WRITE']                                     | 'requires READ access'
        WriteOnlyTopic | [partitions: 2, access: 'READ_WRITE']                                         | 'requires WRITE access'
        ReadWriteTopic | [partitions: 2, access: 'READ']                                               | 'requires READ_WRITE access'
        GenericTopic   | [management: 'EXTERNAL', partitions: 0]                                       | 'partitions must be positive'
        GenericTopic   | [management: 'UNKNOWN']                                                      | 'KafkaTopicManagement'
        GenericTopic   | [management: 'EXTERNAL', pattern: 'WILDCARD']                                 | 'KafkaTopicPattern'
        GenericTopic   | [management: 'EXTERNAL', access: 'ADMIN']                                     | 'KafkaTopicAccess'
    }

    def 'external exact declarations do not require creation inputs and DSL contradiction fails'() {
        expect:
        GenericTopic.Create.With { management KafkaTopicManagement.EXTERNAL }.partitions == null

        when:
        ContractRead.Create.With { management KafkaTopicManagement.EXTERNAL; access KafkaTopicAccess.WRITE }

        then:
        Exception error = thrown()
        error.message.contains('requires READ access')
    }
}

@DSL
class ContractRead extends ReadOnlyTopic {}
