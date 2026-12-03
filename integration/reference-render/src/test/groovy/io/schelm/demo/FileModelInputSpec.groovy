// SPDX-License-Identifier: Apache-2.0
package io.schelm.demo

import io.schelm.api.Application
import io.schelm.api.Environment
import io.schelm.api.EnvironmentProvider
import io.schelm.api.ModelFileLoader
import io.schelm.api.PackageMetadata
import io.schelm.order.OrderApplication
import io.schelm.environment.OrderEnvironment
import io.schelm.ops.OpsEnvironment
import io.schelm.worker.WorkerApplication
import spock.lang.Specification
import spock.lang.TempDir

/** Package-selected types and loose input files, independent of compiled Model artifacts. */
class FileModelInputSpec extends Specification {
    @TempDir File temporaryDirectory

    def '#name selects its concrete Application type from the published Package'() {
        given:
        def shared = ReferenceInputs.sharedEnvironments()
        def selected = name == 'order'
            ? ReferenceInputs.orderEnvironments(shared).environments.test
            : ReferenceInputs.workerEnvironments(shared).environments.test

        when:
        Application application = ReferenceInputs.application(name, selected)

        then:
        application.class == expectedType
        application.environment.is(selected)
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
        def selected = ReferenceInputs.orderEnvironments(ReferenceInputs.sharedEnvironments()).environments.test
        Class<?> schema = ReferenceInputs.metadata('order').rootType('application', Application)

        when:
        def application = ModelFileLoader.load(schema, script, [environment: selected])

        then:
        application.class == OrderApplication
        application.version == '9.8.7'
        application.environment.is(selected)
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
        ['io.schelm.api.EnvironmentProvider', 'io.schelm.order.OrderApplication',
         'io.schelm.worker.WorkerApplication'].every { name ->
            !FileModelInputSpec.classLoader.getResources("META-INF/klum-model/$name.properties").hasMoreElements()
        }
    }

    def '#name Package selects a concrete Environment factory for a loose script'() {
        given:
        File script = new File(temporaryDirectory, 'isolated.groovy')
        script.text = "registryBasePath 'registry.example.com/apps'\n$extra"
        Class<?> schema = ReferenceInputs.metadata(name).rootType('environment', Environment)

        when:
        def environment = ModelFileLoader.load(schema, script)

        then:
        environment.class == expectedType
        environment.name == 'isolated'
        environment.registryBasePath == 'registry.example.com/apps'

        where:
        name       | expectedType     | extra
        'operator' | OpsEnvironment   | ''
        'order'    | OrderEnvironment | "auditDatabase { host 'audit.example.com'; port 5432 }"
    }

    def 'an unpacked Package supplies the same root contract without a model project'() {
        given:
        descriptor("id=unpacked-worker\nversion=1.2.3\napplicationType=${WorkerApplication.name}\n")

        when:
        def metadata = PackageMetadata.fromPackage(temporaryDirectory)

        then:
        metadata.id == 'unpacked-worker'
        metadata.version == '1.2.3'
        metadata.rootType('application', Application) == WorkerApplication
        !metadata.modelClasses.containsKey('environment')
    }

    def 'invalid Package root #type fails before reading the model source'() {
        given:
        descriptor("id=invalid-root\nversion=1\napplicationType=$type\n")

        when:
        PackageMetadata.fromPackage(temporaryDirectory).rootType('application', Application)

        then:
        IllegalArgumentException failure = thrown()
        failure.message.contains("Package 'invalid-root'")
        failure.message.contains('concrete DSL subtype')
        failure.message.contains(type)

        where:
        type << [String.name, Application.name, EnvironmentProvider.name]
    }

    def 'an unknown root class reports its Package and role'() {
        given:
        descriptor('id=unknown-root\nversion=1\napplicationType=missing.UnknownApplication\n')

        when:
        PackageMetadata.fromPackage(temporaryDirectory).rootType('application', Application)

        then:
        IllegalArgumentException failure = thrown()
        failure.message.contains("Package 'unknown-root'")
        failure.message.contains("application type 'missing.UnknownApplication'")
    }

    def 'a missing descriptor identifies the explicitly selected Package directory'() {
        when:
        PackageMetadata.fromPackage(temporaryDirectory)

        then:
        IllegalArgumentException failure = thrown()
        failure.message.contains('Missing Package descriptor')
        failure.message.contains(temporaryDirectory.toString())
    }

    def 'malformed Package metadata is rejected: #text'() {
        given:
        descriptor(text)

        when:
        PackageMetadata.fromPackage(temporaryDirectory)

        then:
        IllegalArgumentException failure = thrown()
        failure.message.contains(expected)

        where:
        text                                                              | expected
        'version=1\napplicationType=example.Application\n'                 | "needs 'id'"
        'id=invalid\napplicationType=example.Application\n'                | "needs 'version'"
        'id=invalid\nversion=1\napplicationType=\n'                        | "Empty 'applicationType'"
        'id=invalid\nversion=1\n'                                         | 'No root types'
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

    private void descriptor(String text) {
        File file = new File(temporaryDirectory, PackageMetadata.DESCRIPTOR_PATH)
        file.parentFile.mkdirs()
        file.text = text
    }
}
