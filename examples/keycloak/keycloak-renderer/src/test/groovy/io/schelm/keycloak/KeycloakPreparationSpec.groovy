// SPDX-License-Identifier: Apache-2.0
package io.schelm.keycloak

import io.schelm.api.FactAssignments
import io.schelm.api.FactBindings
import io.schelm.api.ModelFileLoader
import io.schelm.api.PackageMetadata
import io.schelm.api.ResourceClass
import io.schelm.keycloak.fixture.FixtureEnvironment
import io.schelm.runtime.JointPreparation
import spock.lang.Specification

class KeycloakPreparationSpec extends Specification {
    private static final PackageMetadata METADATA = new PackageMetadata('keycloak', [:], '0.1.0-SNAPSHOT')

    def 'incompatible server and Operator versions retain their precise callable cause'() {
        given:
        def target = environment('test')
        def application = KeycloakApplication.Create.With { version '26.6.4'; resourceClass ResourceClass.MEDIUM }

        when:
        JointPreparation.prepare(new KeycloakPreparer(), METADATA, application, target, bindings(target), getClass().classLoader)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message.contains("Environment 'test' cannot pair Keycloak '26.6.4' with Operator '26.4.7'")
    }

    def 'each stage exposes the original checked target and sizing'() {
        given:
        def test = environment('test')
        def prod = environment('prod')
        def application = KeycloakApplication.Create.With { version '26.4.7'; resourceClass ResourceClass.MEDIUM }

        when:
        def selected = [test, prod].collect {
            JointPreparation.prepare(new KeycloakPreparer(), METADATA, application, it, bindings(it), getClass().classLoader).view()
        }

        then:
        selected*.target*.database*.host == ['postgres-test.database.svc', 'postgres-prod.database.svc']
        selected[0].target.is(test.keycloak)
        selected[1].target.is(prod.keycloak)
        selected[0].sizing.is(test.resourceClasses.MEDIUM)
        selected[1].sizing.is(prod.resourceClasses.MEDIUM)
        selected*.sizing*.cpu == ['250m', '1']
        selected*.sizing*.memory == ['768Mi', '2Gi']
    }

    private static File model(String name) { new File(System.getProperty('schelm.keycloak.models'), name) }

    private static FixtureEnvironment environment(String stage) {
        ModelFileLoader.loadKeyed(FixtureEnvironment, model(stage + '.yaml'), stage, FixtureEnvironment.classLoader)
    }

    private static FactBindings bindings(FixtureEnvironment environment) {
        def source = model('keycloak-assignments.yaml')
        def assignments = ModelFileLoader.fromMap(FactAssignments, ModelFileLoader.readYaml(source), source.absolutePath, METADATA.id)
        FactBindings.forPackage(environment, METADATA.id, assignments)
    }
}
