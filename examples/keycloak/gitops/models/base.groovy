// SPDX-License-Identifier: Apache-2.0
import io.schelm.keycloak.fixture.FixtureEnvironment
import groovy.transform.BaseScript

@BaseScript DelegatingScript modelScript

environments {
    environment(FixtureEnvironment, 'test') {
        resourceClasses {
            resourceClass('MEDIUM') {
                cpu '250m'
                memory '768Mi'
                maxMemory '1Gi'
            }
        }
    }
    environment(FixtureEnvironment, 'prod') {
        resourceClasses {
            resourceClass('MEDIUM') {
                cpu '1'
                memory '2Gi'
                maxMemory '3Gi'
            }
        }
    }
}
