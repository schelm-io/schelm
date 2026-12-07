// SPDX-License-Identifier: Apache-2.0
import example.ops.Platform
import groovy.transform.BaseScript

@BaseScript DelegatingScript modelScript

environments {
    environment(Platform, 'test') { region 'central' }
}
