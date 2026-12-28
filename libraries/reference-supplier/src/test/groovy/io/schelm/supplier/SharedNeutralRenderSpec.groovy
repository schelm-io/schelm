// SPDX-License-Identifier: Apache-2.0
package io.schelm.supplier


import io.schelm.ops.OpsEnvironment
import io.schelm.api.PackageMetadata
import io.schelm.postprocess.ContributionProcessor
import io.schelm.renderexec.ContributionContent
import io.schelm.renderexec.RenderExecutionException
import io.schelm.renderplan.InputRoot
import io.schelm.manifests.kubernetes.configuration.ConfigMap
import io.schelm.manifests.kubernetes.networking.Service
import io.schelm.manifests.kubernetes.workload.Deployment
import io.schelm.manifests.kubernetes.workload.Probe
import io.schelm.manifests.strimzi.topic.KafkaTopic
import io.schelm.manifests.strimzi.user.KafkaUser
import io.schelm.testing.ModelFixtures
import io.schelm.testing.ScriptRenderTest
import io.schelm.testing.YamlDocuments
import spock.lang.*

import java.nio.file.*
import java.security.MessageDigest

import static java.nio.charset.StandardCharsets.UTF_8

class SharedNeutralRenderSpec extends Specification {
    private static final List<String> SELECTED = RenderFixture.KAFKA_PREPARATION + [
        'main.render.groovy', '10-neutral.render.groovy', 'replacement-projection.render.groovy', 'workload.render.groovy',
        'network.render.groovy'] + RenderFixture.KAFKA_RESOURCES
    private static final List<String> HELPERS = ['SharedTargets.groovy', 'SupplierRender.groovy']
    private static final String BUNDLE = 'manifests/output.yaml'

    @TempDir Path sources
    ScriptRenderTest renderer

    def setup() {
        renderer = new ScriptRenderTest(getClass().classLoader,
            [ConfigMap, Deployment, Service, KafkaTopic, KafkaUser].collectEntries { [(it): Path.of(it.protectionDomain.codeSource.location.toURI())] })
        Path original = Path.of(System.getProperty('schelm.renderSources'))
        (RenderFixture.KAFKA_PREPARATION + RenderFixture.KAFKA_RESOURCES +
            ['10-neutral.render.groovy', 'SupplierRender.groovy']).each {
            Files.copy(original.resolve(it), sources.resolve(it))
        }
        // Record the shared ConfigMap input without changing its render body.
        Files.writeString(sources.resolve('10-neutral.render.groovy'),
            '\nprobe.observe(config)\n', StandardOpenOption.APPEND)
        (HELPERS.take(1) + [
            'main.render.groovy', 'workload.render.groovy', 'network.render.groovy', 'combined.render.groovy',
            'default-input.render.groovy', 'default-projection.render.groovy', 'replacement-projection.render.groovy',
            'exchange-prepare.render.groovy', 'exchange-config.render.groovy', 'exchange-workload.render.groovy'
        ]).each { name ->
            getClass().getResourceAsStream("/shared-render/$name").withCloseable {
                Files.copy(it, sources.resolve(name))
            }
        }
    }

    def 'completed config and selected replacement share one snapshot with exact complete output'() {
        given:
        def west = AuthorModels.environment()
        def secondWest = AuthorModels.environment()
        def first = application(west)
        def second = application(secondWest)
        def probe = new Probe()
        def split = prepare(SELECTED)
        def combined = prepare(RenderFixture.KAFKA_PREPARATION + 'combined.render.groovy' + RenderFixture.KAFKA_RESOURCES)
        assert probe.preparations == 0
        assert probe.completions == 0

        when:
        def baseline = run(combined, first, new Probe())
        def snapshot = run(split, first, probe)
        def repeat = run(split, second, probe)
        def docs = documents(snapshot)

        then:
        snapshot.artifacts()*.path() == [BUNDLE]
        snapshot.artifacts().first().origins()*.entryPosition() == [3, 5, 6, 7, 8]
        snapshot.artifacts()*.content() == baseline.artifacts()*.content()
        repeat.artifacts()*.content() == snapshot.artifacts()*.content()
        MessageDigest.getInstance('SHA-256').digest(snapshot.artifacts().first().content().getBytes(UTF_8))
            .encodeHex().toString() == '4c488995fc47c524c736aeb8f63ff8ebeb49b828209608f984507e682a0d73f5'
        docs*.kind == ['ConfigMap', 'Deployment', 'Service', 'KafkaTopic', 'KafkaUser']
        snapshot.transformations()*.processorId().unique() == ['operations', 'schelm']
        probe.preparations == 2
        probe.completions == 2
        probe.defaultProjectionCalls == 0
        probe.selections[0].is(west)
        probe.selections[1].is(secondWest)
        !west.is(secondWest)
        first.app.messaging.deadLetter.is(probe.messagingTopics[0])
        second.app.messaging.deadLetter.is(probe.messagingTopics[1])
        probe.observations.take(4).every { it.is(probe.snapshots[0]) }
        probe.observations.drop(4).every { it.is(probe.snapshots[1]) }
        !probe.snapshots[0].is(probe.snapshots[1])
        probe.observations.take(4).every {
            it.configEntries.is(probe.snapshots[0].configEntries) && it.names.is(probe.snapshots[0].names)
        }

        def config = resource(docs, 'v1', 'ConfigMap', 'neutral-runtime')
        def deployment = resource(docs, 'apps/v1', 'Deployment', 'neutral-runtime-app')
        def service = resource(docs, 'v1', 'Service', 'neutral-runtime-app')
        def topic = resource(docs, 'kafka.strimzi.io/v1', 'KafkaTopic', 'events.dlt')
        def user = resource(docs, 'kafka.strimzi.io/v1', 'KafkaUser', 'neutral-test-kafka')
        config.data == [MESSAGE: 'Grüße', COUNT: '0', APPLICATION: 'alpha', PLATFORM_ZONE: 'west', DEAD_LETTER_TOPIC: 'events.DLT']
        deployment.spec.template.spec.volumes[0].configMap.name == config.metadata.name
        deployment.spec.template.spec.containers*.image == ['example/replacement:1']
        hash(docs) == probe.snapshots.first().configHash
        hash(docs) == '52ccae190c504f23dc3ddb5a72a66e5d40bc37d79ae781020743fc784ce5cd33'
        service.spec.selector == deployment.spec.selector.matchLabels
        topic.spec.topicName == config.data.DEAD_LETTER_TOPIC
        user.spec.authorization.acls[0].resource.name == topic.spec.topicName

        when:
        def changed = documents(run(split, second, new Probe(), 'changed'))
        def scaled = documents(run(split, second, new Probe(), 'alpha', 3))

        then:
        changed[0].data.APPLICATION == 'changed'
        hash(changed) != hash(docs)
        scaled[1].spec.replicas == 3
        hash(scaled) == hash(docs)
        scaled[0] == docs[0]
    }

    def 'the same workload consumer accepts either selected projection and rejects selecting both'() {
        given:
        def replacement = 'replacement-projection.render.groovy'
        def defaultProjection = 'default-projection.render.groovy'
        def defaultEntries = ['default-input.render.groovy'] + SELECTED.collect { it == replacement ? defaultProjection : it }
        def app = application(AuthorModels.environment())
        def probe = new Probe()
        when:
        def result = documents(run(prepare(defaultEntries), app, probe))

        then:
        result*.kind == ['ConfigMap', 'Deployment', 'Service', 'KafkaTopic', 'KafkaUser']
        result[1].spec.template.spec.containers*.image == ['example/default:1']
        probe.defaultProjectionCalls == 1

        when:
        def duplicateProbe = new Probe()
        run(prepare([defaultProjection] + SELECTED), app, duplicateProbe)

        then:
        def duplicate = thrown(RenderExecutionException)
        duplicate.phase() == RenderExecutionException.Phase.DECLARATION
        duplicate.cause.message.contains('Duplicate declared provider')
        duplicateProbe.preparations == 0
        duplicateProbe.defaultProjectionCalls == 0

        when:
        // If a non-selected source were instantiated, this initializer would fail the replacement run.
        Files.writeString(sources.resolve(defaultProjection), """
            @groovy.transform.Field final Object omitted = failOnInstantiation()
            Object failOnInstantiation() { throw new AssertionError('unselected provider instantiated') }
        """, StandardOpenOption.APPEND)
        def selected = documents(run(prepare(SELECTED), app, new Probe()))

        then:
        selected[1].spec.template.spec.containers*.image == ['example/replacement:1']

        when:
        run(prepare(defaultEntries - 'default-input.render.groovy'), app, new Probe())

        then:
        def initializer = thrown(RenderExecutionException)
        initializer.phase() == RenderExecutionException.Phase.INSTANTIATION
        initializer.cause.message == 'unselected provider instantiated'
    }

    def 'conflicting setting fails before completion and the same plan succeeds after that failure'() {
        given:
        def plan = prepare(SELECTED)
        def selected = AuthorModels.environment()
        def fixture = application(selected) { config([PLATFORM_ZONE: 'duplicate']) }
        def probe = new Probe()
        when:
        run(plan, fixture, probe)
        then:
        def failure = thrown(RenderExecutionException)
        failure.phase() == RenderExecutionException.Phase.SCRIPT
        failure.cause.message.contains('Duplicate neutral configuration setting: PLATFORM_ZONE')
        probe.completions == 0
        probe.snapshots.empty

        when:
        run(plan, application(selected), probe)
        def stable = probe.snapshots.first()

        then:
        probe.completions == 1

        when:
        stable.configEntries.put('APPLICATION', 'late')
        then:
        thrown(UnsupportedOperationException)
        when:
        stable.names.clear()
        then:
        thrown(UnsupportedOperationException)
    }

    def 'original entries exchange a completed projection and a published string'() {
        given:
        List<String> entries = ['exchange-prepare.render.groovy', 'exchange-config.render.groovy', 'exchange-workload.render.groovy']
        def app = application(AuthorModels.environment())
        def ready = prepare(entries)
        def early = prepare([entries[0], entries[2], entries[1]])
        def probe = new Probe()
        assert probe.preparations == 0

        when:
        def rendered = documents(run(ready, app, probe))

        then:
        rendered*.kind == ['ConfigMap', 'Deployment']
        probe.preparations == 1
        probe.completions == 1
        probe.observations.size() == 2
        probe.observations.every { it.is(probe.snapshots.first()) }
        hash(rendered) == probe.snapshots.first().configHash

        when:
        def earlyProbe = new Probe()
        run(early, app, earlyProbe)

        then:
        def failure = thrown(RenderExecutionException)
        failure.phase() == RenderExecutionException.Phase.DECLARATION
        failure.cause.message.contains('must precede')
        failure.cause.producer().source().relativePath() == 'exchange-config.render.groovy'
        earlyProbe.preparations == 0

        when:
        def emptyProbe = new Probe()
        Files.writeString(sources.resolve(entries[1]), '')
        run(prepare(entries.take(2)), app, emptyProbe)

        then:
        def empty = thrown(IllegalArgumentException)
        empty.message.contains('no YAML contributions')
        emptyProbe.preparations == 1
    }

    private ScriptRenderTest.PreparedRender prepare(List<String> entries) {
        renderer.prepare(new InputRoot('shared-neutral', sources), entries, HELPERS)
    }

    private record Inputs(NeutralApplication app, OpsEnvironment environment) {}

    private Inputs application(OpsEnvironment env, Closure overrides = null) {
        def app = ModelFixtures.yamlResource(NeutralApplication, getClass().classLoader, 'author/application.yaml', null,
            [:], overrides)
        new Inputs(app, env)
    }

    private static def run(ScriptRenderTest.PreparedRender prepared, Inputs inputs, Probe probe,
                           String applicationSetting = 'alpha', int replicaCount = 1) {
        def operations = new ContributionProcessor.Step('operations', { content, origin ->
            new ContributionContent("# operations\n" + content.content(), content.mediaType())
        })
        def schelm = new ContributionProcessor.Step('schelm', { content, origin ->
            assert content.content().startsWith('# operations\n')
            new ContributionContent("# schelm\n" + content.content(), content.mediaType())
        })
        prepared.render([metadata: new PackageMetadata('neutral', [:]), environment: inputs.environment, model: inputs.app,
            probe: probe, applicationSetting: applicationSetting, replicaCount: replicaCount], BUNDLE, 'fixture', [operations], [schelm], AuthorModels.prepare(inputs.app, inputs.environment).values())
    }

    private static List<Map> documents(def snapshot) {
        YamlDocuments.documents(YamlDocuments.artifact(snapshot, BUNDLE))
    }

    private static Map resource(List<Map> docs, String version, String kind, String name) {
        YamlDocuments.resource(docs, version, kind, name)
    }

    private static String hash(List<Map> docs) { docs[1].spec.template.spec.containers[0].env.find { it.name == 'CONFIG_HASH' }.value }

    static final class Probe {
        List<Object> messagingTopics = []
        int preparations
        int completions
        int defaultProjectionCalls
        String producedText
        final List<OpsEnvironment> selections = []
        final List<NeutralRenderValues> snapshots = []
        final List<NeutralRenderValues> observations = []

        NeutralRenderValues prepare(PackageMetadata metadata, OpsEnvironment environment, NeutralApplication app,
                                    String setting, KafkaRenderInputs inputs) {
            selections.add(environment)
            messagingTopics.add(inputs.topics.deadLetter)
            preparations++
            NeutralRenderValues value = NeutralRenderValues.complete(metadata, environment.platform, inputs.names, app.config + [APPLICATION: setting])
            completions++
            snapshots.add(value)
            value
        }

        NeutralRenderValues prepareStandalone(PackageMetadata metadata, OpsEnvironment environment, NeutralApplication app, String setting) {
            def inputs = AuthorModels.prepare(app, environment).view().messaging
            inputs.managedTopics
            inputs.user
            prepare(metadata, environment, app, setting, inputs)
        }

        void observe(NeutralRenderValues value) {
            assert value.class.is(NeutralRenderValues)
            observations.add(value)
        }

        String resolveDefault(String imageName) {
            defaultProjectionCalls++
            imageName
        }
    }
}
