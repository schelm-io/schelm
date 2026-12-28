// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderer

import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Key
import io.schelm.distribution.ProductDescriptor
import io.schelm.targets.FieldShape
import io.schelm.targets.TargetField
import io.schelm.targets.TargetResource
import spock.lang.Specification
import spock.lang.TempDir
import java.nio.file.Path

/** Trusted descriptor policy is checked before any Model or Script is evaluated. */
class ScriptPackageRendererSpec extends Specification {
    @TempDir Path temporary

    static ProductDescriptor descriptor(List<Class<?>> selected) {
        ProductDescriptor.fromStruct([format: '2', representation: 'compiled', runtime: '2',
            kind: 'application', preparation: [mode: 'trivial'], id: 'neutral', version: '1', jars: ['lib/targets.jar'],
            roots: [application: [type: 'neutral.Application', jar: 'lib/targets.jar']], renderer: [script: [:]],
            targets: [[jar: 'lib/targets.jar', types: selected*.name]],
            scripts: [directory: 'render', entries: ['10-neutral.render.groovy']]], 'trusted test declaration')
    }
    static Path owner(Class type) { Path.of(type.protectionDomain.codeSource.location.toURI()) }

    def 'GVK versions may share one explicit scope but conflicting scope authority fails'() {
        when:
        new ScriptPackageRenderer(descriptor([ClusterV1, ClusterV2]), [(ClusterV1.name): owner(ClusterV1), (ClusterV2.name): owner(ClusterV2)], getClass().classLoader)

        then:
        noExceptionThrown()

        when:
        new ScriptPackageRenderer(descriptor([ClusterV1, NamespacedV3]), [(ClusterV1.name): owner(ClusterV1), (NamespacedV3.name): owner(NamespacedV3)], getClass().classLoader)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message.contains('Conflicting target-owned resource scopes')
    }

    def 'declared target needs exact defining source and public unkeyed metadata contract'() {
        when:
        new ScriptPackageRenderer(descriptor([target]), [(target.name): owner(target)], getClass().classLoader)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message.contains(diagnostic)

        where:
        target | diagnostic
        NonDslTarget | 'must be a concrete Klum Schema'
        MissingMetadata | 'TargetResource'
        MalformedMetadata | 'Invalid TargetResource GVK'
        KeyedTarget | 'unkeyed Create factory'
    }

    def 'an invalid selected target fails registration even if the Script never renders it'() {
        given:
        def owners = [(ClusterV1.name): owner(ClusterV1), (ReservedWireTarget.name): owner(ReservedWireTarget)]

        when:
        new ScriptPackageRenderer(descriptor([ClusterV1, ReservedWireTarget]), owners, getClass().classLoader)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message.contains(ReservedWireTarget.name)
        failure.message.contains("reserved wire name 'kind'")
    }

    def 'an inherited public Create factory does not construct its subclass'() {
        given:
        def loader = new GroovyClassLoader(getClass().classLoader)
        Class<?> inherited = loader.parseClass(new GroovyCodeSource('''
            package io.schelm.renderer
            import com.blackbuild.klum.ast.runtime.generated.GeneratedMaterializationToken
            import io.schelm.targets.TargetResource
            @TargetResource(scope = TargetResource.Scope.CLUSTER, apiVersion = 'neutral.example/v1',
                kind = 'Cluster', schemaSha256 = '0000000000000000000000000000000000000000000000000000000000000000')
            class InheritedFactory extends ClusterV1 {
                InheritedFactory(ClusterV1.Builder builder, GeneratedMaterializationToken token) {
                    super(builder, token)
                }
            }
        ''', 'InheritedFactory.groovy', owner(ClusterV1).toString()))
        assert inherited.getField('Create').get(null).modelType == ClusterV1

        when:
        new ScriptPackageRenderer(descriptor([inherited]), [(inherited.name): owner(inherited)], loader)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message.contains('exact public unkeyed Create factory')

        cleanup:
        loader.close()
    }

    def 'target author must declare scope explicitly'() {
        when:
        new GroovyClassLoader(getClass().classLoader).withCloseable { loader ->
            loader.parseClass('''
                import io.schelm.targets.TargetResource
                @TargetResource(apiVersion='v1', kind='Unqualified', schemaSha256='unused')
                class UnqualifiedTarget {}
            ''')
        }

        then:
        def failure = thrown(org.codehaus.groovy.control.MultipleCompilationErrorsException)
        failure.message.contains('scope')
    }

    def 'same target binary name does not authorize another defining artifact'() {
        when:
        new ScriptPackageRenderer(descriptor([ClusterV1]), [(ClusterV1.name): temporary], getClass().classLoader)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message.contains('explicitly declared target owner')
    }
}

@DSL @TargetResource(scope = TargetResource.Scope.CLUSTER, apiVersion = 'neutral.example/v1', kind = 'Cluster', schemaSha256 = '0000000000000000000000000000000000000000000000000000000000000000')
class ClusterV1 {}
@DSL @TargetResource(scope = TargetResource.Scope.CLUSTER, apiVersion = 'neutral.example/v2', kind = 'Cluster', schemaSha256 = '0000000000000000000000000000000000000000000000000000000000000000')
class ClusterV2 {}
@DSL class MissingMetadata {}
@DSL @TargetResource(scope = TargetResource.Scope.NAMESPACED, apiVersion = 'neutral.example/v1', kind = 'Keyed', schemaSha256 = '0000000000000000000000000000000000000000000000000000000000000000')
class KeyedTarget { @Key String name }

@DSL @TargetResource(scope = TargetResource.Scope.NAMESPACED, apiVersion = ' ', kind = 'Malformed', schemaSha256 = '0000000000000000000000000000000000000000000000000000000000000000')
class MalformedMetadata {}

@DSL @TargetResource(scope = TargetResource.Scope.NAMESPACED, apiVersion = 'neutral.example/v3', kind = 'Cluster', schemaSha256 = '0000000000000000000000000000000000000000000000000000000000000000')
class NamespacedV3 {}

@DSL
@TargetResource(scope = TargetResource.Scope.CLUSTER, apiVersion = 'neutral.example/v1', kind = 'Reserved',
    schemaSha256 = '0000000000000000000000000000000000000000000000000000000000000000')
class ReservedWireTarget {
    @TargetField(name = 'kind', operation = 'alias', presence = 'unused', schemaPath = '/kind',
        shape = FieldShape.SCALAR, valueType = String)
    String alias
}

@TargetResource(scope = TargetResource.Scope.CLUSTER, apiVersion = 'neutral.example/v1', kind = 'NonDsl',
    schemaSha256 = '0000000000000000000000000000000000000000000000000000000000000000')
class NonDslTarget {}
