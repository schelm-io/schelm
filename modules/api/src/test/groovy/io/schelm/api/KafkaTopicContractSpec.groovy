// SPDX-License-Identifier: Apache-2.0
package io.schelm.api

import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Validate
import com.blackbuild.klum.ast.runtime.KlumConstruction
import com.blackbuild.klum.ast.runtime.KlumObjectSupport
import com.blackbuild.klum.ast.runtime.validation.KlumValidationException
import com.blackbuild.klum.ast.runtime.validation.KlumValidationOrigin
import spock.lang.Issue
import spock.lang.See
import spock.lang.Specification
import spock.lang.Tag

class KafkaTopicContractSpec extends Specification {
    @Tag('documentary')
    @See('https://github.com/schelm-io/schelm/blob/main/docs/adopter-journey/author-testing.md#share-intrinsic-validation-through-an-interface')
    @Issue('https://github.com/schelm-io/schelm/issues/127')
    def 'a managed writer and an external prefix reader share the provisioning rule'() {
        when:
        def writer = WriteOnlyTopic.Create.FromStruct([partitions: 2])
        def reader = ReadOnlyTopic.Create.FromStruct([management: 'EXTERNAL', pattern: 'PREFIX'])

        then:
        writer.management == KafkaTopicManagement.MANAGED
        writer.pattern == KafkaTopicPattern.LITERAL
        writer.partitions == 2
        reader.management == KafkaTopicManagement.EXTERNAL
        reader.pattern == KafkaTopicPattern.PREFIX
        reader.partitions == null

        when:
        ReadOnlyTopic.Create.FromStruct([pattern: 'PREFIX'])

        then:
        def failure = thrown(KlumValidationException)
        def issues = failure.validationResults*.issues.flatten()
        issues.any { it.level == Validate.Level.ERROR &&
            it.message.contains('managed Kafka topics require LITERAL pattern; PREFIX selectors must be EXTERNAL') }
    }

    def 'both direction Models retain the interface finding for explicit verification'() {
        when:
        def model = KlumConstruction.withoutAutomaticVerification { type.Create.FromStruct(input) }
        def validation = KlumObjectSupport.of(model).validation
        def result = validation.result

        then:
        result.issues.size() == 1
        def issue = result.issues.first()
        issue.level == Validate.Level.ERROR
        issue.member == 'Rules.provisioningContract()'
        issue.message.contains(message)
        issue.origins == [KlumValidationOrigin.methodRule(
            KafkaTopicProvisioning.Rules.getDeclaredMethod('provisioningContract'))] as Set

        when:
        validation.verify()

        then:
        def failure = thrown(KlumValidationException)
        failure.validationResults.any { it.is(result) }
        validation.result.issues.first().is(issue)

        where:
        type           | input                                                     | message
        WriteOnlyTopic | [:]                                                       | 'managed Kafka topics require partitions'
        ReadOnlyTopic  | [management: 'EXTERNAL', pattern: 'PREFIX', partitions: 2] | 'PREFIX selectors cannot declare partitions'
    }

    def 'a rule reached through two interface paths runs once during completion'() {
        given:
        InheritedProvisioningTopic.patternReads = 0

        when:
        def topic = KlumConstruction.withoutAutomaticVerification { InheritedProvisioningTopic.Create.One() }

        then:
        InheritedProvisioningTopic.patternReads == 1

        when:
        KlumObjectSupport.of(topic).validation.verify()

        then:
        thrown(KlumValidationException)
        InheritedProvisioningTopic.patternReads == 1
    }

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

interface FirstProvisioningPath extends KafkaTopicProvisioning {}
interface SecondProvisioningPath extends KafkaTopicProvisioning {}

@DSL
class InheritedProvisioningTopic implements FirstProvisioningPath, SecondProvisioningPath {
    static int patternReads

    @Override KafkaTopicManagement getManagement() { KafkaTopicManagement.MANAGED }
    @Override Integer getPartitions() { 2 }

    @Override
    KafkaTopicPattern getPattern() {
        patternReads++
        KafkaTopicPattern.PREFIX
    }
}
