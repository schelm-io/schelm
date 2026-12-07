// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderer

import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Field
import com.blackbuild.klum.ast.FieldType
import io.schelm.api.*
import spock.lang.Specification

class KafkaTopicProjectionSpec extends Specification {
    def 'external references need neither partitions nor replicas and prefixes create no resource'() {
        given:
        def selected = platform(null)
        def kafka = ProjectionKafka.Create.With {
            facts selected
            first { management KafkaTopicManagement.EXTERNAL; access KafkaTopicAccess.READ; pattern KafkaTopicPattern.PREFIX }
            second { management KafkaTopicManagement.EXTERNAL; access KafkaTopicAccess.READ_WRITE }
        }

        expect:
        topics(kafka, [first: 'Sources.', second: 'Control'], context()).empty
        tuples(StrimziKafkaUserProjection.from(kafka, [first: 'Sources.', second: 'Control'], context())) == [
            ['topic', 'Sources.', 'prefix', 'Read', '*'],
            ['topic', 'Sources.', 'prefix', 'Describe', '*'],
            ['topic', 'Control', 'literal', 'Read', '*'],
            ['topic', 'Control', 'literal', 'Write', '*'],
            ['topic', 'Control', 'literal', 'Describe', '*'],
            ['group', 'client-group', 'literal', 'Read', '*']
        ] as Set
    }

    def 'a single read-write reference gets group Read and a write-only reference does not'() {
        given:
        def selected = platform(null)
        def readerWriter = ProjectionKafka.Create.With {
            facts selected
            first { management KafkaTopicManagement.EXTERNAL; access KafkaTopicAccess.READ_WRITE }
        }
        def writer = ProjectionKafka.Create.With {
            facts selected
            first { management KafkaTopicManagement.EXTERNAL; access KafkaTopicAccess.WRITE }
        }

        expect:
        tuples(StrimziKafkaUserProjection.from(readerWriter, [first: 'Control'], context())) == [
            ['topic', 'Control', 'literal', 'Read', '*'],
            ['topic', 'Control', 'literal', 'Write', '*'],
            ['topic', 'Control', 'literal', 'Describe', '*'],
            ['group', 'client-group', 'literal', 'Read', '*']
        ] as Set
        tuples(StrimziKafkaUserProjection.from(writer, [first: 'Control'], context())) == [
            ['topic', 'Control', 'literal', 'Write', '*'],
            ['topic', 'Control', 'literal', 'Describe', '*']
        ] as Set
    }

    def 'managed creation requires replicas but external-only projection does not inspect them'() {
        given:
        def selected = platform(replicas)
        def kafka = ProjectionKafka.Create.With {
            facts selected
            first { partitions 2; access KafkaTopicAccess.WRITE }
        }

        when:
        topics(kafka, [first: 'Orders'], context())

        then:
        IllegalArgumentException error = thrown()
        error.message.contains('topicReplicas must be positive')

        where:
        replicas << [null, 0, -1]
    }

    def 'custom base topic requires declared access while GenericTopic can opt in explicitly'() {
        given:
        def selected = platform(1)
        def kafka = ProjectionKafka.Create.With {
            facts selected
            first { management KafkaTopicManagement.EXTERNAL }
        }

        when:
        StrimziKafkaUserProjection.from(kafka, [first: 'Existing'], context())

        then:
        IllegalArgumentException error = thrown()
        error.message.contains("'first' needs an explicit access policy")
    }

    def 'shared exact references retain access and one desired-state owner without configuration merging'() {
        given:
        def selected = namedPlatform(1, strategy)
        def kafka = ProjectionKafka.Create.With {
            facts selected
            first { partitions 3; access KafkaTopicAccess.WRITE }
            second { management KafkaTopicManagement.EXTERNAL; access KafkaTopicAccess.READ }
        }
        def names = resolved(kafka)

        expect:
        topics(kafka, names, context())*.topicName == ['Shared']
        tuples(StrimziKafkaUserProjection.from(kafka, names, context())) == [
            ['topic', 'Shared', 'literal', 'Read', '*'],
            ['topic', 'Shared', 'literal', 'Write', '*'],
            ['topic', 'Shared', 'literal', 'Describe', '*'],
            ['group', 'client-group', 'literal', 'Read', '*']
        ] as Set
        StrimziKafkaUserProjection.from(kafka, names, context()).acls.size() == 2

        where:
        strategy << ['shared', 'qualified', 'fallback']
    }

    def 'competing managed and incompatible external declarations fail before either projection'() {
        given:
        def selected = namedPlatform(1, strategy)
        def kafka = ProjectionKafka.Create.With {
            facts selected
            first { partitions 3; access KafkaTopicAccess.WRITE }
            second { management responsibility; partitions count; access KafkaTopicAccess.READ }
        }

        when:
        resolved(kafka)

        then:
        IllegalArgumentException error = thrown()
        error.message.contains(message)
        error.message.contains('first') && error.message.contains('second') && error.message.contains('Shared')
        error.message.contains('Model ') && error.message.contains('construction ')

        where:
        strategy    | responsibility               | count | message
        'shared'    | KafkaTopicManagement.MANAGED  | 3     | 'competing managed declarations'
        'qualified' | KafkaTopicManagement.MANAGED  | 3     | 'competing managed declarations'
        'fallback'  | KafkaTopicManagement.MANAGED  | 3     | 'competing managed declarations'
        'shared'    | KafkaTopicManagement.EXTERNAL | 2     | 'incompatible partition requirements'
        'qualified' | KafkaTopicManagement.EXTERNAL | 2     | 'incompatible partition requirements'
        'fallback'  | KafkaTopicManagement.EXTERNAL | 2     | 'incompatible partition requirements'
    }

    def 'same text for a literal and a prefix denotes different selectors'() {
        given:
        def selected = namedPlatform(1, strategy)
        def kafka = ProjectionKafka.Create.With {
            facts selected
            first { partitions 2; access KafkaTopicAccess.WRITE }
            second { management KafkaTopicManagement.EXTERNAL; pattern KafkaTopicPattern.PREFIX; access KafkaTopicAccess.READ }
        }

        expect:
        topics(kafka, resolved(kafka), context()).size() == 1
        StrimziKafkaUserProjection.from(kafka, resolved(kafka), context()).acls*.patternType == ['literal', 'prefix', 'literal']

        where:
        strategy << ['shared', 'qualified', 'fallback']
    }

    def 'two external exact references and linked aliases are not competing owners'() {
        given:
        def selected = namedPlatform(null, strategy)
        def kafka = ProjectionKafka.Create.With {
            facts selected
            first { management KafkaTopicManagement.EXTERNAL; access KafkaTopicAccess.READ }
            second { management KafkaTopicManagement.EXTERNAL; access KafkaTopicAccess.WRITE }
        }
        def topic = GenericTopic.Create.With { partitions 2; access KafkaTopicAccess.WRITE }
        def aliasFacts = platform(1)
        def alias = AliasedKafka.Create.With { facts aliasFacts; original topic; alias topic }

        expect:
        topics(kafka, resolved(kafka), context()).empty
        topics(alias, [original: 'Shared', alias: 'Shared'], context()).size() == 1
        topics(alias, [original: 'Shared', alias: 'Shared'],
            new KafkaRenderContext('client', 'test', [original: 'one', alias: 'one']))*.resourceName == ['one']
        StrimziKafkaUserProjection.from(alias, [original: 'Shared', alias: 'Shared'], context()).acls.size() == 1

        where:
        strategy << ['shared', 'qualified', 'fallback']
    }

    def 'linked aliases must agree on their Kubernetes resource identity'() {
        given:
        def selected = platform(1)
        def topic = GenericTopic.Create.With { partitions 2; access KafkaTopicAccess.WRITE }
        def kafka = AliasedKafka.Create.With { facts selected; original topic; alias topic }
        def names = [original: 'Shared', alias: 'Shared']
        def overrides = new KafkaRenderContext('client', 'test', [original: 'one', alias: other])

        when:
        topics(kafka, names, overrides)

        then:
        IllegalArgumentException error = thrown()
        error.message.contains(message)

        where:
        other     | message
        'two'     | 'different Kubernetes resources'
        'INVALID' | "explicit Kubernetes resource name for 'alias'"
    }

    def 'constructs the first admitted row before validating a later resource name'() {
        given:
        def selected = platform(1)
        def kafka = ProjectionKafka.Create.With {
            facts selected
            first { partitions 2; access KafkaTopicAccess.WRITE }
            second { partitions 3; access KafkaTopicAccess.WRITE }
        }
        def overrides = new KafkaRenderContext('client', 'test', [second: 'INVALID'])
        def constructionFailure = new IllegalArgumentException('first topic construction failed')

        when:
        StrimziKafkaTopicProjection.from(kafka, [first: 'Orders', second: 'Returns'], overrides) {
            String resource, String physical, KafkaTopic topic, KafkaFacts facts, KafkaRenderContext input ->
                assert resource == 'orders' && physical == 'Orders'
                assert topic.is(kafka.first) && facts.is(selected) && input.is(overrides)
                throw constructionFailure
        }

        then:
        def failure = thrown(IllegalArgumentException)
        failure.is(constructionFailure)
    }

    def 'topic target snapshots config labels and annotations in source iteration order'() {
        given:
        Map<String, Object> config = ['retention.ms': 3000, 'cleanup.policy': 'delete']
        Map<String, String> labels = [team: 'ops', app: 'client']
        Map<String, String> annotations = [purpose: 'test', source: 'deployment']
        def target = new StrimziKafkaTopic('orders', 'Orders', 'kafka', 2, 1, config, labels, annotations)

        when:
        config['retention.ms'] = 6000
        labels.clear()
        annotations['format'] = 'yaml'

        then:
        target.config == ['retention.ms': 3000, 'cleanup.policy': 'delete']
        target.config.keySet().toList() == ['retention.ms', 'cleanup.policy']
        target.labels == [team: 'ops', app: 'client']
        target.resourceLabels.keySet().toList() == ['team', 'app', 'strimzi.io/cluster']
        target.annotations == [purpose: 'test', source: 'deployment']
        target.annotations.keySet().toList() == ['purpose', 'source']
    }

    def 'normalization unions only exact resource type name pattern and host identities'() {
        given:
        def user = StrimziKafkaUserProjection.from('client', 'kafka', [
            new StrimziKafkaAcl('topic', 'Same', ['Read', 'Describe']),
            new StrimziKafkaAcl('topic', 'Same', ['Write', 'Describe']),
            new StrimziKafkaAcl('topic', 'Same', ['Read'], 'prefix'),
            new StrimziKafkaAcl('topic', 'Same', ['Read'], 'literal', 'host.example'),
            new StrimziKafkaAcl('group', 'Same', ['Read'])])

        expect:
        user.acls.collect { [it.resourceType, it.resourceName, it.patternType, it.host, it.operations] } == [
            ['topic', 'Same', 'literal', '*', ['Read', 'Describe', 'Write']],
            ['topic', 'Same', 'prefix', '*', ['Read']],
            ['topic', 'Same', 'literal', 'host.example', ['Read']],
            ['group', 'Same', 'literal', '*', ['Read']]]
    }

    private static List<StrimziKafkaTopic> topics(Kafka kafka, Map<String, String> names, KafkaRenderContext context) {
        StrimziKafkaTopicProjection.from(kafka, names, context) {
            String resourceName, String topicName, KafkaTopic topic, KafkaFacts facts, KafkaRenderContext input ->
                assert kafka.topics.values().any { it.is(topic) }
                assert facts.is(kafka.facts)
                assert input.is(context)
                new StrimziKafkaTopic(resourceName, topicName, facts.clusterName, topic.partitions, facts.topicReplicas,
                    [:], input.labels, input.annotations)
        }
    }

    private static KafkaFacts namedPlatform(Integer count, String strategy) {
        KafkaFacts.Create.With {
            clusterName 'kafka'; topicReplicas count
            userNaming '{application}'; consumerGroupNaming '{user}-group'
            credentialManagement KafkaCredentialManagement.PLATFORM_GENERATED
            if (strategy == 'shared') explicitTopicNaming first: 'Shared', second: 'Shared'
            else if (strategy == 'qualified') applicationTopicNaming client: [first: 'Shared', second: 'Shared']
            else topicNaming(ExplicitNamingStrategy) {
                names second: 'Shared'
                application('client') { names first: 'Shared' }
            }
        }
    }

    private static Map<String, String> resolved(Kafka kafka) {
        kafka.resolveTopicNames(ProjectionEnvironment.Create.With('test') {}, 'client')
    }

    private static KafkaFacts platform(Integer count) {
        KafkaFacts.Create.With {
            clusterName 'kafka'
            topicReplicas count
            userNaming '{application}'
            consumerGroupNaming '{user}-group'
            credentialManagement KafkaCredentialManagement.PLATFORM_GENERATED
        }
    }
    private static KafkaRenderContext context() { new KafkaRenderContext('client', 'test') }
    private static Set tuples(StrimziKafkaUser user) {
        def identities = user.acls.collect { [it.resourceType, it.resourceName, it.patternType, it.host] }
        assert identities.size() == identities.toSet().size()
        assert user.acls.every { it.operations.size() == it.operations.toSet().size() }
        user.acls.collectMany { acl -> acl.operations.collect { [acl.resourceType, acl.resourceName, acl.patternType, it, acl.host] } } as Set
    }
}

@DSL class CustomAccessTopic extends KafkaTopic {}
@DSL class ProjectionKafka extends Kafka {
    CustomAccessTopic first
    GenericTopic second
}
@DSL class AliasedKafka extends Kafka {
    @Field(FieldType.LINK) GenericTopic original
    @Field(FieldType.LINK) GenericTopic alias
}

@DSL class ProjectionEnvironment extends Environment {}
