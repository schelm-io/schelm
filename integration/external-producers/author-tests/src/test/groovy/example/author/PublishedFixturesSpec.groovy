// SPDX-License-Identifier: Apache-2.0
package example.author


import io.schelm.ops.OpsEnvironment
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
        def selected = ModelFixtures.yamlResource(OpsEnvironment, getClass().classLoader,
            'author/environment.yaml', 'test')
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
        OperatorFixtures.environment().platform.zone == 'fixture-region'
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
    @Field(FieldType.LINK) OpsEnvironment environment
}

@CompileStatic class LocalFactory {
    static LocalFixture create(OpsEnvironment environment) {
        LocalFixture.Create.With([environment: environment]) {}
    }
}
