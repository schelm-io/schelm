// SPDX-License-Identifier: Apache-2.0
package io.schelm.demo

import io.schelm.api.Application
import io.schelm.api.Environment
import io.schelm.api.ModelFileLoader
import io.schelm.order.OrderApplication
import io.schelm.ops.OpsEnvironment
import io.schelm.worker.WorkerApplication
import spock.lang.Specification
import spock.lang.TempDir

/** Package-selected types and loose input files, independent of compiled Model artifacts. */
class FileModelInputSpec extends Specification {
    @TempDir File temporaryDirectory

    def '#name selects its concrete Application type from the published Package'() {
        when:
        Application application = ReferenceInputs.application(name)

        then:
        application.class == expectedType
        !application.hasProperty('environment')
        ReferenceInputs.metadata(name).version == '0.1.0-SNAPSHOT'

        where:
        name     | expectedType
        'order'  | OrderApplication
        'worker' | WorkerApplication
    }

    def 'a renamed edited script loads directly without a package or registered script class'() {
        given:
        File script = new File(temporaryDirectory, 'any-name.groovy')
        script.text = '''
version '9.8.7'
workload { replicas 2 }
config {
    reservationTimeout java.time.Duration.ofSeconds(30)
    maximumOrderSize 100
}
'''
        Class<?> schema = ReferenceInputs.metadata('order').rootType('application', Application)

        when:
        def application = ModelFileLoader.load(schema, script)

        then:
        application.class == OrderApplication
        application.version == '9.8.7'
        !application.hasProperty('environment')
        application.config.maximumOrderSize == 100
        !script.text.readLines().any { it.startsWith('package ') }
    }

    def 'the integration classpath contains no compiled Model scripts or classpath descriptors'() {
        expect:
        ['All_environment', 'Order_application', 'Order_environments',
         'Worker_application', 'Worker_environments'].every { name ->
            FileModelInputSpec.classLoader.getResource("$name.class") == null &&
                FileModelInputSpec.classLoader.getResource("io/schelm/demo/$name.class") == null
        }
        ['io.schelm.api.Environment', 'io.schelm.order.OrderApplication',
         'io.schelm.worker.WorkerApplication'].every { name ->
            !FileModelInputSpec.classLoader.getResources("META-INF/klum-model/$name.properties").hasMoreElements()
        }
    }

    def 'the published Operator selects the concrete DSL and the invocation supplies the stage key'() {
        given:
        File script = new File(temporaryDirectory, 'arbitrary-name.groovy')
        script.text = "registryBasePath 'registry.example.com/apps'\n"
        Class<?> schema = ReferenceInputs.metadata('operator').rootType('environment', Environment)

        when:
        def environment = ModelFileLoader.loadKeyed(schema, script, 'test', schema.classLoader)

        then:
        environment.class == OpsEnvironment
        environment.name == 'test'
        environment.registryBasePath == 'registry.example.com/apps'
        ReferenceInputs.descriptor('order').environmentType() == null
    }

    def 'missing model input identifies the file before construction'() {
        given:
        File missing = new File(temporaryDirectory, 'missing.groovy')

        when:
        ModelFileLoader.load(WorkerApplication, missing)

        then:
        IllegalArgumentException failure = thrown()
        failure.message.contains(missing.absolutePath)
    }

}
