import example.ops.Platform
import groovy.transform.BaseScript
@BaseScript DelegatingScript modelScript

environments {
    environment(Platform, 'test') { region 'central' }
}
