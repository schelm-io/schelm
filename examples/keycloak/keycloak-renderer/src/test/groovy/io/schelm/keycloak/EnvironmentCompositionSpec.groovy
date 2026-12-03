// SPDX-License-Identifier: Apache-2.0
package io.schelm.keycloak

import io.schelm.api.EnvironmentProvider
import io.schelm.api.ModelFileLoader
import io.schelm.api.ResourceClass
import io.schelm.keycloak.fixture.FixtureEnvironment
import spock.lang.Specification

class EnvironmentCompositionSpec extends Specification {
    def 'incompatible server and Operator versions retain their precise callable cause'() {
        given:
        File models = new File(System.getProperty('schelm.keycloak.models'))
        EnvironmentProvider base = ModelFileLoader.load(EnvironmentProvider,
            new File(models, 'base.groovy'), [:], null, FixtureEnvironment.classLoader)
        def renderer = new KeycloakPackageRenderer()
        def target = ModelFileLoader.composeEnvironments(KeycloakEnvironments, base, new File(models, 'environments.yaml')).environments.test
        def application = KeycloakApplication.Create.With { version '26.6.4'; environment target; resourceClass ResourceClass.MEDIUM }
        def metadata = new io.schelm.api.PackageMetadata('keycloak', [:], '0.1.0-SNAPSHOT')

        when:
        renderer.render(metadata, target, application, null)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message.contains("Environment 'test' cannot pair Keycloak '26.6.4' with Operator '26.4.7'")
    }

    def 'the package composes typed Environments without modifying the shared base'() {
        given:
        File models = new File(System.getProperty('schelm.keycloak.models'))
        EnvironmentProvider base = ModelFileLoader.load(EnvironmentProvider,
            new File(models, 'base.groovy'), [:], null, FixtureEnvironment.classLoader)
        def baseTest = base.environments.test
        def baseProd = base.environments.prod

        when:
        def environments = ModelFileLoader.composeEnvironments(KeycloakEnvironments, base, new File(models, 'environments.yaml')).environments

        then:
        environments.test.database.host == 'postgres-test.database.svc'
        environments.prod.database.host == 'postgres-prod.database.svc'
        environments.test.resolveResourceClass(ResourceClass.MEDIUM).cpu == '250m'
        environments.prod.resolveResourceClass(ResourceClass.MEDIUM).cpu == '1'
        !environments.test.resolveResourceClass(ResourceClass.MEDIUM).is(baseTest.resolveResourceClass(ResourceClass.MEDIUM))
        base.environments.test.is(baseTest)
        base.environments.prod.is(baseProd)
        baseTest.resolveResourceClass(ResourceClass.MEDIUM).memory == '768Mi'
        baseProd.resolveResourceClass(ResourceClass.MEDIUM).memory == '2Gi'
    }
}
