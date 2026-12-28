// SPDX-License-Identifier: Apache-2.0
package io.schelm.supplier


import io.schelm.ops.OpsEnvironment
import io.schelm.api.PackageMetadata
import io.schelm.renderplan.InputRoot
import io.schelm.manifests.kubernetes.configuration.ConfigMap
import io.schelm.manifests.strimzi.topic.KafkaTopic
import io.schelm.manifests.strimzi.user.KafkaUser
import io.schelm.testing.ScriptRenderTest

import java.nio.file.Path

/** Supplier-owned selections, metadata and policy; shared support owns only mechanics. */
final class RenderFixture {
    static final List<String> KAFKA_PREPARATION = ['provide-kafka-topics.render.groovy', 'prepare-kafka-user.render.groovy'].asImmutable()
    static final List<String> KAFKA_RESOURCES = ['2-kafka.render.groovy', '3-kafka-user.render.groovy'].asImmutable()
    static final List<String> ENTRIES = (KAFKA_PREPARATION + ['prepare-neutral.render.groovy',
        '10-neutral.render.groovy'] + KAFKA_RESOURCES + '20-options.render.groovy').asImmutable()
    static final ScriptRenderTest RENDERER = new ScriptRenderTest(RenderFixture.classLoader,
        [ConfigMap, KafkaTopic, KafkaUser].collectEntries { [(it): Path.of(it.protectionDomain.codeSource.location.toURI())] })

    static ScriptRenderTest.PreparedRender prepare(Path sources = Path.of(System.getProperty('schelm.renderSources'))) {
        RENDERER.prepare(new InputRoot('standard-supplier', sources), ENTRIES, ['SupplierRender.groovy'])
    }

    static def render(ScriptRenderTest.PreparedRender prepared, NeutralApplication application, OpsEnvironment selected = AuthorModels.environment()) {
        // No Operations or Schelm ownership postprocessors in this Supplier-level test.
        prepared.render(
            [metadata: new PackageMetadata('neutral', [:]), environment: selected, model: application],
            'application.yaml', 'fixture', [], [], AuthorModels.prepare(application, selected).values())
    }
}
