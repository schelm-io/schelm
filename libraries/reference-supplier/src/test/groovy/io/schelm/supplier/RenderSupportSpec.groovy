// SPDX-License-Identifier: Apache-2.0
package io.schelm.supplier

import io.schelm.api.PackageMetadata
import io.schelm.renderexec.RenderExecutionException
import io.schelm.renderplan.InputRoot
import io.schelm.manifests.kubernetes.configuration.ConfigMap
import io.schelm.testing.ScriptRenderTest
import io.schelm.testing.YamlDocuments
import spock.lang.Specification
import spock.lang.TempDir
import java.nio.file.Files
import java.nio.file.Path

class RenderSupportSpec extends Specification {
    @TempDir Path sources

    def 'Supplier catalog rejects a wrong defining artifact'() {
        when:
        new ScriptRenderTest(getClass().classLoader,
            [(ConfigMap): Path.of(RenderFixture.protectionDomain.codeSource.location.toURI())])
        then:
        def failure = thrown(IllegalArgumentException)
        failure.message.contains('fixture target owner')
    }

    def 'original entry cannot render an undeclared target through the support seam'() {
        given:
        def renderer = new ScriptRenderTest(getClass().classLoader,
            [(ConfigMap): Path.of(ConfigMap.protectionDomain.codeSource.location.toURI())])
        def prepared = renderer.prepare(new InputRoot('supplier', Path.of(System.getProperty('schelm.renderSources'))),
            RenderFixture.ENTRIES, ['SupplierRender.groovy'])
        def application = AuthorModels.application()
        def selected = AuthorModels.environment()
        when:
        prepared.render(
            [metadata: new PackageMetadata('neutral', [:]), environment: selected, model: application],
            'application.yaml', 'fixture', [], [], AuthorModels.prepare(application, selected).values())
        then:
        def failure = thrown(RenderExecutionException)
        failure.phase() == RenderExecutionException.Phase.FACTORY
        failure.cause instanceof IllegalArgumentException
        failure.cause.message.contains('No factory/backend registration')
        failure.source().relativePath() == '2-kafka.render.groovy'
    }
    def 'prepared handle cannot be executed through an unrelated target configuration'() {
        given:
        def unrelated = new ScriptRenderTest(getClass().classLoader,
            [(ConfigMap): Path.of(ConfigMap.protectionDomain.codeSource.location.toURI())])
        def prepared = RenderFixture.prepare()
        def application = AuthorModels.application()
        def selected = AuthorModels.environment()
        def bindings = [metadata: new PackageMetadata('neutral', [:]), environment: selected, model: application]
        // This plan emits ConfigMap, KafkaTopic and KafkaUser: all three scopes belong to its handle.
        def snapshot = prepared.render(bindings, 'application.yaml', 'fixture', [], [], AuthorModels.prepare(application, selected).values())
        assert YamlDocuments.documents(YamlDocuments.artifact(snapshot, 'application.yaml'))*.kind ==
            ['ConfigMap', 'KafkaTopic', 'KafkaUser']
        when:
        unrelated.render(prepared, bindings, 'application.yaml', 'fixture', [], [])
        then:
        def failure = thrown(MissingMethodException)
        failure.method == 'render'
        failure.type == ScriptRenderTest
    }
    def 'a tree-written resource states its scope and joins the duplicate check'() {
        given:
        Files.writeString(sources.resolve('10-secret.render.groovy'), """
            import io.schelm.targets.TargetResource.Scope
            2.times {
                render(Scope.NAMESPACED) {
                    put 'apiVersion', 'external-secrets.io/v1'
                    put 'kind', 'ExternalSecret'
                    nest('metadata') { put 'name', 'sample'; put 'namespace', 'sample-namespace' }
                }
            }
        """)
        def renderer = new ScriptRenderTest(getClass().classLoader,
            [(ConfigMap): Path.of(ConfigMap.protectionDomain.codeSource.location.toURI())])
        def prepared = renderer.prepare(new InputRoot('tree', sources), ['10-secret.render.groovy'], [])
        def application = AuthorModels.application()
        def selected = AuthorModels.environment()

        when:
        prepared.render([metadata: new PackageMetadata('neutral', [:]), environment: selected, model: application],
            'application.yaml', 'fixture', [], [])

        then:
        def failure = thrown(Exception)
        failure.toString().contains('DUPLICATE_RESOURCE') || failure.message?.contains('DUPLICATE_RESOURCE')
    }

    def 'scope declarations belong to one invocation of a reused prepared render'() {
        given:
        Files.writeString(sources.resolve('10-secret.render.groovy'), """
            import io.schelm.targets.TargetResource.Scope
            declaredScopes.eachWithIndex { scopeName, index ->
                render(Scope.valueOf(scopeName)) {
                    put 'apiVersion', 'external-secrets.io/v1'
                    put 'kind', 'ExternalSecret'
                    nest('metadata') { put 'name', "sample-\$index" }
                }
            }
        """)
        def renderer = new ScriptRenderTest(getClass().classLoader,
            [(ConfigMap): Path.of(ConfigMap.protectionDomain.codeSource.location.toURI())])
        def prepared = renderer.prepare(new InputRoot('tree', sources), ['10-secret.render.groovy'], [])
        def application = AuthorModels.application()
        def selected = AuthorModels.environment()
        def bindings = { List scopeNames ->
            [metadata: new PackageMetadata('neutral', [:]), environment: selected, model: application,
             declaredScopes: scopeNames]
        }

        when: 'the first invocation declares two scopes for one kind'
        prepared.render(bindings(['NAMESPACED', 'CLUSTER']), 'application.yaml', 'fixture', [], [])

        then:
        def failure = thrown(RenderExecutionException)
        failure.cause.message.contains('Conflicting resource scopes for external-secrets.io/ExternalSecret')

        when: 'the same handle renders again with its own single declaration'
        def snapshot = prepared.render(bindings(['CLUSTER']), 'application.yaml', 'fixture', [], [])

        then:
        YamlDocuments.documents(YamlDocuments.artifact(snapshot, 'application.yaml'))*.kind == ['ExternalSecret']
    }
}
