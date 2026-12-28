// SPDX-License-Identifier: Apache-2.0
package io.schelm.api

import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.runtime.KlumObjectSupport
import spock.lang.Specification

import static io.schelm.api.FactSelectionFailure.Reason.*

class FactBindingsSpec extends Specification {
    def 'a Package assignment selects the original Fact ahead of the fallback and settles the scoped claim'() {
        given:
        def environment = newEnvironment(['backend.events': 'secondary'])
        def domain = BindingDomain.Create.With {}
        def selected = FactBindings.forPackage(environment, 'orders')

        expect:
        selected.mount('backend', 'supplier').require('events', 'kafka', domain, KafkaFacts, 'primary').is(environment.secondary)
        FactBindings.forPackage(environment, 'other').mount('backend', 'supplier')
            .require('events', 'kafka', domain, KafkaFacts, 'primary').is(environment.primary)

        when:
        selected.verifyAllAssignmentsClaimed()

        then:
        noExceptionThrown()
    }

    def 'named selection reports missing and incompatible Facts with both declaration locations'() {
        given:
        def environment = newEnvironment(['backend.events': key])
        def domain = BindingDomain.Create.With {}
        def binding = FactBindings.forPackage(environment, 'orders').mount('backend', 'supplier')

        when:
        binding.require('events', 'kafka', domain, KafkaFacts, 'primary')

        then:
        def failure = thrown(FactSelectionFailure)
        failure.reason == reason
        failure.role == 'backend.events'
        failure.domainPath == 'supplier/kafka'
        failure.source == KlumObjectSupport.of(domain).constructionPath
        failure.factName == key
        failure.factSource == KlumObjectSupport.of(environment.facts[key] ?: environment).constructionPath
        failure.assignmentSource == KlumObjectSupport.of(environment.factAssignments.orders).constructionPath
        failure.assignmentMember == '/roles/backend.events'
        failure.expectedType == KafkaFacts.name
        failure.actualType == actualType
        failure.candidates == ['primary', 'secondary']

        where:
        key       | reason     | actualType
        'absent'  | MISSING    | null
        'storage' | WRONG_TYPE | PostgresFacts.name
    }

    def 'unique selection accepts one original typed Fact and rejects ambiguity and absence'() {
        given:
        def unique = newEnvironment([:], false)
        def ambiguous = newEnvironment()
        def domain = BindingDomain.Create.With {}

        expect:
        FactBindings.forPackage(unique, 'orders').requireUnique('events', 'kafka', domain, KafkaFacts).is(unique.primary)

        when:
        FactBindings.forPackage(ambiguous, 'orders').requireUnique('events', 'kafka', domain, KafkaFacts)

        then:
        def conflict = thrown(FactSelectionFailure)
        conflict.reason == AMBIGUOUS
        conflict.candidates == ['primary', 'secondary']
        conflict.assignmentSource == null
        conflict.assignmentMember == null

        when:
        FactBindings.forPackage(unique, 'orders').requireUnique('events', 'kafka', domain, OtherBindingFact)

        then:
        def absent = thrown(FactSelectionFailure)
        absent.reason == MISSING
        absent.candidates.empty
        absent.factName == null
    }

    def 'explicit selection must agree with the assignment and preserve original Environment identity'() {
        given:
        def environment = newEnvironment(['events': 'primary'])
        def domain = BindingDomain.Create.With {}
        def explicit = explicitMember == 'unrelated' ? newEnvironment().primary : environment.facts[explicitMember]

        expect:
        FactBindings.forPackage(environment, 'orders').require('events', 'kafka', domain, KafkaFacts, null, environment.primary)
            .is(environment.primary)
        FactBindings.forPackage(environment, 'other').require('events', 'kafka', domain, KafkaFacts, 'primary', environment.secondary)
            .is(environment.secondary)

        when:
        FactBindings.forPackage(environment, 'orders').require('events', 'kafka', domain, KafkaFacts, null, explicit)

        then:
        def failure = thrown(FactSelectionFailure)
        failure.reason == CONFLICT
        failure.factName == 'primary'
        failure.factSource == KlumObjectSupport.of(explicit).constructionPath
        failure.actualType == explicit.class.name

        where:
        explicitMember << ['secondary', 'storage', 'unrelated']
    }

    def 'claims are shared between mounts of one role scope and unclaimed assignments identify the unknown role'() {
        given:
        def environment = newEnvironment(['backend.unused': 'secondary', 'backend.events': 'primary'])
        def domain = BindingDomain.Create.With {}
        def binding = FactBindings.forPackage(environment, 'orders')

        expect:
        binding.mount('backend', 'first').require('events', 'kafka', domain, KafkaFacts).is(environment.primary)

        when:
        binding.mount('backend', 'second').require('events', 'kafka', domain, KafkaFacts)

        then:
        def conflict = thrown(FactSelectionFailure)
        conflict.reason == CONFLICT
        conflict.role == 'backend.events'
        conflict.domainPath == 'second/kafka'

        when:
        binding.verifyAllAssignmentsClaimed()

        then:
        def unused = thrown(FactSelectionFailure)
        unused.reason == UNKNOWN_ROLE
        unused.role == 'backend.unused'
        unused.factName == 'secondary'
        unused.assignmentMember == '/roles/backend.unused'
        unused.candidates == ['backend.unused']
    }

    def 'a role segment cannot claim another Supplier namespace'() {
        given:
        def binding = FactBindings.forPackage(newEnvironment(), 'orders')

        when:
        binding.mount('backend.events', 'supplier')

        then:
        def invalid = thrown(IllegalArgumentException)
        invalid.message == "Invalid role segment 'backend.events'"
    }

    private static BindingEnvironment newEnvironment(Map<String, String> assignments = [:], boolean includeSecondary = true) {
        BindingEnvironment.Create.With('test') {
            if (includeSecondary) secondary { clusterName 'secondary' }
            primary { clusterName 'primary' }
            storage { host 'database.test'; port 5432 }
            if (assignments) factAssignments { factAssignment('orders') { roles assignments } }
        }
    }
}

@DSL
class BindingEnvironment extends Environment {
    KafkaFacts primary
    KafkaFacts secondary
    PostgresFacts storage
}

@DSL
class BindingDomain extends Domain {}

@DSL
class OtherBindingFact extends Fact {}
