// SPDX-License-Identifier: Apache-2.0
package example

import childmodel.KafkaEndpoint
import childmodel.PublishedRoute
import childmodel.TopicDonor
import groovy.transform.TypeChecked
import io.schelm.projection.ProjectionConstructor

import java.lang.reflect.Modifier

class MultiDonorProbe {
    @TypeChecked
    static void verify() {
        def primary = new TopicDonor(physicalName: 'primary')
        def audit = new TopicDonor(physicalName: 'audit')
        def application = new ApplicationInput(name: 'orders', primary: primary)
        def environment = new EnvironmentInput(region: 'west', audit: audit)
        def kafka = new KafkaEndpoint(host: 'broker')
        def config = new MultiDonorConfig(environment, application, kafka)
        assert config.application.is(application)
        assert config.environment.is(environment)
        assert config.kafka.is(kafka)
        assert config.label == 'orders@west/broker'
        assert config.audit.sink.is(audit) && config.audit.source.is(primary)
        assert config.audit.address == 'primary->audit'
        assert config.route.destination.is(primary) && config.route.origin.is(audit) && config.route.kafka.is(kafka)
        assert config.reverseRoute.destination.is(audit) && config.reverseRoute.origin.is(primary)
        assert config.route.address == 'broker/audit:primary'
        assert config.reverseRoute.address == 'broker/primary:audit'
        assert !config.reverseRoute.is(config.route)
        assert config.route.class.is(PublishedRoute)
        def definingJar = PublishedRoute.protectionDomain.codeSource.location
        assert new File(definingJar.toURI()).name == 'projection-test-child-0.1.0-SNAPSHOT.jar'
        assert KafkaEndpoint.protectionDomain.codeSource.location == definingJar
        assert TopicDonor.protectionDomain.codeSource.location == definingJar
        assert MultiDonorConfig.protectionDomain.codeSource.location != definingJar

        def parent = MultiDonorConfig.getConstructor(EnvironmentInput, ApplicationInput, KafkaEndpoint)
        def child = PublishedRoute.getConstructor(TopicDonor, KafkaEndpoint, TopicDonor)
        assert MultiDonorConfig.declaredConstructors.length == 1 && PublishedRoute.declaredConstructors.length == 1
        assert parent.isAnnotationPresent(ProjectionConstructor) && child.isAnnotationPresent(ProjectionConstructor)
        ['application', 'environment', 'kafka'].each { name ->
            def field = MultiDonorConfig.getDeclaredField(name)
            assert Modifier.isPrivate(field.modifiers) && Modifier.isFinal(field.modifiers)
            assert !MultiDonorConfig.methods*.name.contains("set${name.capitalize()}".toString())
        }
    }
}
