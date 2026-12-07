// SPDX-License-Identifier: Apache-2.0
package example

import childmodel.KafkaEndpoint
import groovy.transform.TypeChecked

@TypeChecked
class DonorConstructorCalls {
    static void use(EnvironmentInput environment, ApplicationInput application, KafkaEndpoint kafka) {
        new MultiDonorConfig(environment, application)
        new MultiDonorConfig(application, environment, kafka)
        new MultiDonorConfig(environment, application, kafka).environment = environment
    }
}
