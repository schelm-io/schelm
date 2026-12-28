// SPDX-License-Identifier: Apache-2.0
package example.author

import groovy.transform.CompileStatic
import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Field
import com.blackbuild.klum.ast.FieldType
import io.schelm.supplier.*
import example.ops.OperatorFixtures
import io.schelm.testing.ModelFixtures
import spock.lang.Specification

class PublishedFixturesSpec extends Specification {
    def 'published Supplier classes supply explicit neutral context to the concrete Application extension'() {
        given:
        def environment = AuthorModels.environment()
        when:
        def application = ExtendedApplication.Create.With(version: '1') {}
        then:
        !application.hasProperty('environment')
        AuthorModels.prepare(application, environment).view().messaging.facts.is(environment.messaging)
        application.serviceLabel == 'external'
        AuthorModels.application().version == '1'
    }

    def 'published UTF8 resources use the shared production loader with explicit Environment selection'() {
        given:
        def environments = ModelFixtures.yamlResource(SupplierEnvironments, getClass().classLoader,
            'author/environments.yaml', null, [:])
        def selected = environments.environments.test
        when:
        def application = ModelFixtures.yamlResource(ExtendedApplication, getClass().classLoader,
            'author/application.yaml', null)
        then:
        AuthorModels.prepare(application, selected).view().messaging.facts.is(selected.messaging)
        application.config == [MESSAGE: 'Grüße', COUNT: '0']
        application.serviceLabel == 'external'
        selected.messaging.clusterName == 'neutral'
    }

    def 'Operations owns its minimal valid Environment fixture'() {
        expect:
        OperatorFixtures.environment().name == 'fixture'
        OperatorFixtures.environment().region == 'fixture-region'
    }

    def 'test DSL compiles generated Builders with a compile-only compiler'() {
        given:
        def environment = AuthorModels.environment()
        expect:
        LocalFactory.create(environment).environment.is(environment)
    }

    def 'an absent resource retains useful fixture identity'() {
        when:
        ModelFixtures.yamlResource(ExtendedApplication, getClass().classLoader, 'author/absent.yaml', null, [:])
        then:
        def failure = thrown(IllegalArgumentException)
        failure.message.contains('author/absent.yaml')
    }
}

@DSL class LocalFixture {
    @Field(FieldType.LINK) SupplierEnvironment environment
}

@CompileStatic class LocalFactory {
    static LocalFixture create(SupplierEnvironment environment) {
        LocalFixture.Create.With([environment: environment]) {}
    }
}
