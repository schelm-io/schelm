// SPDX-License-Identifier: Apache-2.0
package io.schelm.demo

import io.schelm.api.ExplicitNamingStrategy
import io.schelm.api.ModelFileLoader
import io.schelm.api.TemplateNamingStrategy
import io.schelm.order.OrderApplicationAssembler
import io.schelm.worker.WorkerApplication
import io.schelm.worker.WorkerApplicationAssembler
import io.schelm.worker.WorkerEnvironments
import groovy.json.JsonSlurper
import spock.lang.Specification
import spock.lang.TempDir

import java.util.jar.JarFile

/** Real YAML inputs share the Groovy construction/context and published Schema boundaries. */
class YamlModelInputSpec extends Specification {
    @TempDir File directory

    def 'Order YAML supplies Duration configuration and accepts ordinary deployment overrides'() {
        given:
        def selected = ReferenceInputs.orderEnvironments(ReferenceInputs.sharedEnvironments()).environments.test

        when:
        def application = OrderApplicationAssembler.materialize(selected,
            ReferenceInputs.applicationSource('order')) { config { maximumOrderSize 250 } }

        then:
        application.environment.is(selected)
        application.config.reservationTimeout == java.time.Duration.ofSeconds(30)
        application.config.maximumOrderSize == 250
        application.messaging.facts.is(selected.messaging)
    }

    def 'YAML application input binds the selected Environment and accepts ordinary Builder overrides'() {
        given:
        def shared = ReferenceInputs.sharedEnvironments()
        def selected = ReferenceInputs.workerEnvironments(shared).environments.test

        when:
        def application = WorkerApplicationAssembler.materialize(selected,
            ReferenceInputs.applicationSource('worker')) { workload { replicas 3 } }

        then:
        application.version == '0.1.0'
        application.workload.replicas == 3
        application.environment.is(selected)
        application.services.messaging.facts.is(selected.messaging)
        shared.environments.test.messaging.topicNaming instanceof TemplateNamingStrategy
    }

    def 'YAML domain helper #operation selects an explicit strategy without polymorphic input'() {
        given:
        def selected = ReferenceInputs.sharedEnvironments().environments.test
        File source = yaml("version: '0.1.0'\nworkload: {replicas: 1}\nservices:\n  messaging:\n    $operation: $value\n")

        when:
        def application = ModelFileLoader.load(WorkerApplication, source, [environment: selected])

        then:
        application.services.messaging.topicNaming.class == strategy
        application.services.messaging.resolveTopicNames(selected, 'order-worker').jobs == physicalName
        selected.messaging.topicNaming instanceof TemplateNamingStrategy
        selected.messaging.topicNaming.template == '{application}-{topic}'

        where:
        operation             | value                       | strategy                 | physicalName
        'templateTopicNaming' | '"{environment}-{topic}"'   | TemplateNamingStrategy   | 'test-jobs'
        'explicitTopicNaming' | '{jobs: Existing.Jobs}'      | ExplicitNamingStrategy   | 'Existing.Jobs'
    }

    def 'YAML Fact helper #operation overrides copied defaults without changing the base'() {
        given:
        def shared = ReferenceInputs.sharedEnvironments()
        File source = yaml("environments:\n  test:\n    messaging:\n      $operation: $value\n")

        when:
        def inputs = WorkerEnvironments.Create.ForBase(shared, source)
        def selected = inputs.environments.test
        def application = ModelFileLoader.load(WorkerApplication,
            ReferenceInputs.applicationSource('worker'), [environment: selected])

        then:
        inputs.sourceEnvironments.is(shared)
        !selected.is(shared.environments.test)
        selected.messaging.topicNaming.class == strategy
        application.services.messaging.topicNaming.is(selected.messaging.topicNaming)
        application.services.messaging.resolveTopicNames(selected, 'order-worker').jobs == physicalName
        selected.resourceClasses.MEDIUM.cpu == '250m'
        shared.environments.test.messaging.topicNaming.template == '{application}-{topic}'

        where:
        operation             | value                       | strategy                 | physicalName
        'templateTopicNaming' | '"{environment}-{topic}"'   | TemplateNamingStrategy   | 'test-jobs'
        'explicitTopicNaming' | '{jobs: Existing.Jobs}'      | ExplicitNamingStrategy   | 'Existing.Jobs'
    }

    def 'invalid YAML #reason identifies its source and rejected input'() {
        given:
        File source = yaml(text)
        def selected = ReferenceInputs.sharedEnvironments().environments.test

        when:
        ModelFileLoader.load(WorkerApplication, source, [environment: selected])

        then:
        RuntimeException failure = thrown()
        failure.message.contains(source.absolutePath)
        failure.message.contains(detail)

        where:
        reason              | text                                      | detail
        'root sequence'     | '- application\n'                         | 'mapping'
        'unknown field'     | 'versoin: typo\n'                         | '/versoin'
        'wrong scalar type' | 'version: 123\n'                          | '/version'
        'null'              | 'version: null\n'                         | '/version'
        'context injection' | 'environment: {name: prod}\n'            | '/environment'
        'malformed YAML'    | 'workload: [\n'                           | '#/workload (line '
        'subtype selection' | 'services:\n  messaging:\n    topicNaming: {template: x}\n' | '/services/messaging/topicNaming'
    }

    def 'unknown Environment selection and unknown envelope fields fail before composition'() {
        given:
        def shared = ReferenceInputs.sharedEnvironments()

        when:
        WorkerEnvironments.Create.ForBase(shared, yaml(text))

        then:
        IllegalArgumentException failure = thrown()
        failure.message.contains(detail)
        shared.environments.keySet() == ['test', 'prod'] as Set

        where:
        text                                      | detail
        'environments: {missing: {}}\n'            | "unknown base Environment 'missing'"
        'environments: {}\nsourceEnvironments: {}\n' | "expected only an 'environments' map"
    }

    def '#relativeSource links to the schema extracted from its exact Package binary'() {
        given:
        File source = new File(System.getProperty('schelm.operatorDirectory'), relativeSource)
        String prefix = '# $schema: '
        String header = source.readLines().first()
        File schemaFile = new File(source.parentFile, header.substring(prefix.length())).canonicalFile
        File archive = new File(System.getProperty("schelm.package.$packageName"))

        expect:
        header.startsWith(prefix)
        schemaFile.isFile()
        new JsonSlurper().parse(schemaFile).'$schema' == 'https://json-schema.org/draft/2020-12/schema'
        new JarFile(archive).withCloseable { jar ->
            def entry = jar.getJarEntry("META-INF/schelm/json-schema/${schemaFile.name}")
            entry != null && jar.getInputStream(entry).withCloseable { it.bytes == schemaFile.bytes }
        }

        where:
        relativeSource                                                      | packageName
        'order-model/models/application.acme-order-application.yaml'          | 'order'
        'worker-model/models/application.acme-worker-application.yaml'        | 'worker'
        'worker-model/models/environments.acme-worker-environments.yaml'      | 'worker'
        'order-model/models/environments.acme-order-environments.yaml'        | 'order'
    }

    private File yaml(String text) {
        File file = new File(directory, "input-${directory.list().length}.yaml")
        file.text = text
        file
    }
}
