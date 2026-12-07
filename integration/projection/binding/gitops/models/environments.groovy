// SPDX-License-Identifier: Apache-2.0
import io.schelm.ops.OpsEnvironment
import groovy.transform.BaseScript

@BaseScript DelegatingScript modelScript

environments {
    environment(OpsEnvironment, 'test') {}
}
