// SPDX-License-Identifier: Apache-2.0
package io.schelm.supplier

import io.schelm.api.PackageMetadata
import io.schelm.renderplan.InputRoot
import io.schelm.targets.pinned.*
import io.schelm.testing.ScriptRenderTest

import java.nio.file.Path

/** Supplier-owned selections, metadata and policy; shared support owns only mechanics. */
final class RenderFixture {
    static final List<String> ENTRIES = ['prepare-neutral.render.groovy', '10-neutral.render.groovy', '2-kafka.render.groovy', '20-options.render.groovy'].asImmutable()
    static final ScriptRenderTest RENDERER = new ScriptRenderTest(RenderFixture.classLoader,
        Path.of(ConfigMap.protectionDomain.codeSource.location.toURI()), [ConfigMap, KafkaTopic, KafkaUser])

    static ScriptRenderTest.PreparedRender prepare(Path sources = Path.of(System.getProperty('schelm.renderSources'))) {
        RENDERER.prepare(new InputRoot('standard-supplier', sources), ENTRIES, ['SupplierRender.groovy'])
    }

    static def render(ScriptRenderTest.PreparedRender prepared, NeutralApplication application) {
        // No Operations or Schelm ownership postprocessors in this Supplier-level test.
        prepared.render(
            [metadata: new PackageMetadata('neutral', [:]), environment: application.environment, model: application],
            'application.yaml', 'fixture', [], [])
    }
}
