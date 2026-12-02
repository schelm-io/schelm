// SPDX-License-Identifier: Apache-2.0
package io.schelm.api

import com.blackbuild.klum.ast.Builder
import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Default
import com.blackbuild.klum.ast.Field
import com.blackbuild.klum.ast.FieldType
import com.blackbuild.klum.ast.PostApply
import com.blackbuild.klum.ast.PostCreate
import com.blackbuild.klum.ast.Required
import spock.lang.Specification
import spock.lang.TempDir

/** The production loader must not wrap root Struct creation in another application callback. */
class LoaderLifecycleSpec extends Specification {
    @TempDir File directory
    def setup() { LoaderTrace.events.clear() }

    def 'YAML runs input then completed context and overrides before one lifecycle tail'() {
        given:
        File source = new File(directory, 'input.yaml')
        source.text = "note: input\nname: authored\n"
        def completedFacts = KafkaFacts.Create.With(clusterName: 'selected')
        Closure overrides = { note 'override'; name 'deployed' }
        def originalDelegate = overrides.delegate

        when:
        def model = ModelFileLoader.load(LoaderInput, source, [facts: completedFacts], overrides)

        then:
        model.name == 'deployed'
        model.facts.is(completedFacts)
        model.derived == 'deployed@selected'
        LoaderTrace.events == ['create', 'input', 'override', 'apply:selected', 'default']
        overrides.delegate.is(originalDelegate)
    }

    def '#route preserves context before authored commands and one lifecycle tail'() {
        given:
        def facts = KafkaFacts.Create.With(clusterName: 'selected')
        Map input = [checkContext: 'selected', note: 'input', name: 'authored']
        String text = "checkContext: selected\nnote: input\nname: authored\n"
        File source = new File(directory, 'input.yaml')
        source.setText(text, 'UTF-8')
        Closure overrides = { note 'override'; name 'deployed' }
        when:
        def model = route == 'File' ? ModelFileLoader.load(LoaderInput, source, [facts: facts], overrides) :
            route == 'text' ? ModelFileLoader.loadYaml(LoaderInput, text, 'classpath:/input.yaml', null, [facts: facts], overrides) :
            ModelFileLoader.fromMap(LoaderInput, input, 'authored-map', null, [facts: facts], overrides)
        then:
        model.facts.is(facts)
        model.derived == 'deployed@selected'
        LoaderTrace.events == ['create', 'linked:selected', 'input', 'override', 'apply:selected', 'default']
        where:
        route << ['File', 'text', 'Map']
    }

    def 'explicit keys retain identity and reject a missing or extraneous key'() {
        expect:
        ModelFileLoader.loadYaml(KafkaDeploymentInput, '{}', 'named.yaml', 'chosen').applicationId == 'chosen'
        ModelFileLoader.fromMap(KafkaDeploymentInput, [:], 'named-map', 'chosen').applicationId == 'chosen'
        when:
        ModelFileLoader.fromMap(schema, [:], 'named-map', key)
        then:
        thrown(IllegalArgumentException)
        where:
        schema               | key
        KafkaDeploymentInput | null
        OptionalLoaderInput  | 'extraneous'
    }

    def 'structured routes keep optional absence and reserve selected LINKs'() {
        expect:
        ModelFileLoader.loadYaml(OptionalLoaderInput, '{}', 'optional.yaml', null).facts == null
        ModelFileLoader.fromMap(OptionalLoaderInput, [:], 'optional-map', null, [facts: null]).facts == null
        when:
        ModelFileLoader.fromMap(LoaderInput, [facts: [:]], 'reserved-map', null,
            [facts: KafkaFacts.Create.With(clusterName: 'selected')])
        then:
        def failure = thrown(IllegalArgumentException)
        failure.message.contains('reserved-map#/facts')
        LoaderTrace.events.empty
    }

    def 'required context and authored root keys retain original Schema failures'() {
        when:
        ModelFileLoader.loadYaml(schema, text, 'actual-source', key)
        then:
        RuntimeException failure = thrown()
        failure.message.contains(fact)
        where:
        schema               | text                           | key      | fact
        RequiredLoaderInput  | '{}'        | null     | 'facts'
        KafkaDeploymentInput | 'applicationId: replaced'      | 'chosen' | '/applicationId'
    }

    def 'source named text retains production parser admission and sanitized facts'() {
        when:
        ModelFileLoader.loadYaml(OptionalLoaderInput, text, 'resource:/actual.yaml', null)
        then:
        def failure = thrown(StructuredInputProblem)
        failure.source() == 'resource:/actual.yaml'
        failure.line() > 0
        !failure.toString().contains('PRIVATE_CANARY')
        !failure.cause.toString().contains('PRIVATE_CANARY')
        where:
        text << ["facts: null\nfacts: PRIVATE_CANARY", "{}\n---\n{}", "1: PRIVATE_CANARY", 'facts: [PRIVATE_CANARY']
    }

    def 'text decoding preserves exact numbers through ordinary construction'() {
        when:
        def value = ModelFileLoader.loadYaml(NumericLoaderInput,
            'integer: 9223372036854775808\ndecimal: 0.12345678901234567890123456789', 'numbers.yaml', null)
        then:
        value.integer == new BigInteger('9223372036854775808')
        value.decimal == new BigDecimal('0.12345678901234567890123456789')
    }

    def 'invalid later YAML input prevents caller overrides and retains its input path'() {
        given:
        File source = new File(directory, 'invalid.yaml')
        source.text = "note: earlier\nunknown: rejected\n"
        boolean overrideRan = false

        when:
        ModelFileLoader.load(LoaderInput, source, [:]) { overrideRan = true }

        then:
        RuntimeException failure = thrown()
        failure.message.contains(source.absolutePath)
        failure.message.contains('/unknown')
        LoaderTrace.events == ['create', 'earlier']
        !overrideRan
    }

    def 'filename-keyed input cannot provide or replace its own construction identity'() {
        given:
        File source = new File(directory, 'selected.yaml')
        source.text = 'applicationId: different\n'

        when:
        ModelFileLoader.load(KafkaDeploymentInput, source)

        then:
        RuntimeException failure = thrown()
        failure.message.contains(source.absolutePath)
        failure.message.contains('/applicationId')
    }
}

class LoaderTrace { static final List<String> events = [] }

@DSL
class LoaderInput {
    String name
    @Required @Field(FieldType.LINK) KafkaFacts facts
    String derived
    @Builder.Method void note(String value) { LoaderTrace.events << value }
    @Builder.Method void checkContext(String expected) {
        assert facts.clusterName == expected
        LoaderTrace.events << ('linked:' + facts.clusterName)
    }
    @PostCreate void created() { LoaderTrace.events << 'create' }
    @PostApply void applied() { LoaderTrace.events << ('apply:' + facts?.clusterName) }
    @Default void defaults() { derived = name + '@' + facts.clusterName; LoaderTrace.events << 'default' }
}

@DSL
class OptionalLoaderInput {
    @Field(FieldType.LINK) KafkaFacts facts
}

@DSL
class NumericLoaderInput {
    BigInteger integer
    BigDecimal decimal
}

@DSL
class RequiredLoaderInput {
    @Required @Field(FieldType.LINK) KafkaFacts facts
}
