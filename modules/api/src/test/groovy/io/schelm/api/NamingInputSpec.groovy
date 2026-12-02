// SPDX-License-Identifier: Apache-2.0
package io.schelm.api

import spock.lang.Specification

/** Naming operations construct owned strategies and preserve Template/value semantics. */
class NamingInputSpec extends Specification {
    def 'ordinary structured helper selects different deadLetter names by application identity'() {
        given:
        def facts = KafkaFacts.Create.FromStruct([applicationTopicNaming: [
            'sync-service': [deadLetter: 'sync.DLT'],
            'api-service': [deadLetter: 'api.DLT']]], 'environment.yaml')
        def environment = QueryEnvironment.Create.With('prod') {}

        expect:
        facts.topicNaming.nameFor(environment, facts, null, 'sync-service', 'deadLetter') == 'sync.DLT'
        facts.topicNaming.nameFor(environment, facts, null, 'api-service', 'deadLetter') == 'api.DLT'
    }

    def 'qualified lookup precedes shared fallback and missing names fail'() {
        given:
        def naming = ExplicitNamingStrategy.Create.With {
            names deadLetter: 'shared.DLT', audit: 'audit'
            application('sync-service') { names deadLetter: 'sync.DLT' }
        }
        def environment = QueryEnvironment.Create.With('prod') {}

        expect:
        naming.nameFor(environment, null, null, 'sync-service', 'deadLetter') == 'sync.DLT'
        naming.nameFor(environment, null, null, 'api-service', 'deadLetter') == 'shared.DLT'
        naming.nameFor(environment, null, null, 'sync-service', 'audit') == 'audit'

        when:
        naming.nameFor(environment, null, null, 'api-service', 'missing')

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message.contains("application 'api-service', topic 'missing'")
    }

    def 'blank and empty qualified mappings are rejected at model completion'() {
        when:
        KafkaFacts.Create.FromStruct([applicationTopicNaming: ['sync-service': names]], 'environment.yaml')

        then:
        thrown(Exception)

        where:
        names << [[deadLetter: ' '], [(' '): 'topic'], [:]]
    }

    def 'shared mappings still reject blank keys and values'() {
        when:
        ExplicitNamingStrategy.Create.FromStruct([names: values])

        then:
        thrown(Exception)

        where:
        values << [[first: ' '], [(' '): 'Topic']]
    }

    def 'structured template helper creates the concrete owned strategy'() {
        when:
        def facts = KafkaFacts.Create.FromStruct(
            [templateTopicNaming: '{application}-{topic}'], 'facts.yaml')

        then:
        facts.topicNaming instanceof TemplateNamingStrategy
        facts.topicNaming.template == '{application}-{topic}'
    }

    def 'structured explicit helper can replace an already configured template strategy'() {
        when:
        def facts = KafkaFacts.Create.With {
            templateTopicNaming '{application}-{topic}'
            applyStruct(
                [explicitTopicNaming: [jobs: 'Existing.Jobs']], 'facts.yaml')
        }

        then:
        facts.topicNaming instanceof ExplicitNamingStrategy
        facts.topicNaming.names == [jobs: 'Existing.Jobs']
    }

    def 'the same domain helper remains usable in a value-only defaults Template'() {
        given:
        def defaults = KafkaFacts.Create.Template.FromStruct(
            [templateTopicNaming: '{application}-{topic}'])

        when:
        def facts = KafkaFacts.Template.With(defaults) {
            KafkaFacts.Create.With { clusterName 'production' }
        }

        then:
        facts.topicNaming instanceof TemplateNamingStrategy
        facts.topicNaming.template == '{application}-{topic}'
        facts.clusterName == 'production'
        defaults.topicNaming.template == '{application}-{topic}'
    }
}
