// SPDX-License-Identifier: Apache-2.0
package io.schelm.supplier

import io.schelm.api.ModelFileLoader
import spock.lang.*

class ModelFilesSpec extends Specification {
    @TempDir File temporary

    def 'actual #extension files select typed Environment and load Application with the same LINK'() {
        given:
        File environments = new File(temporary, 'environments.' + extension)
        environments.setText(environmentText, 'UTF-8')
        File applicationFile = new File(temporary, 'application.' + extension)
        applicationFile.setText(applicationText, 'UTF-8')
        when:
        def definition = ModelFileLoader.load(SupplierEnvironments, environments)
        def selected = definition.environments.test
        def application = ModelFileLoader.load(NeutralApplication, applicationFile)
        then:
        selected.platform.zone == 'west'
        !application.hasProperty('environment')
        AuthorModels.prepare(application, selected).view().messaging.facts.is(selected.messaging)
        application.config == [MESSAGE: 'false', COUNT: '0']
        application.optionalOutput.enabled == false
        application.messaging.deadLetter.partitions == 1
        where:
        extension | environmentText | applicationText
        'yaml' | '''environments:
  test:
    platform: {zone: west}
    messaging:
      bootstrapServers: 'kafka.example:9093'
      clusterName: neutral
      topicReplicas: 1
      explicitTopicNaming: {deadLetter: events.DLT}
      userNaming: '{application}-{environment}-kafka'
      credentialManagement: PLATFORM_GENERATED
''' | '''version: '1'
config: {MESSAGE: 'false', COUNT: '0'}
optionalOutput: {enabled: false}
'''
        'groovy' | '''environment('test') {
    platform { zone 'west' }
    messaging {
        bootstrapServers 'kafka.example:9093'
        clusterName 'neutral'
        topicReplicas 1
        explicitTopicNaming(deadLetter: 'events.DLT')
        userNaming '{application}-{environment}-kafka'
        credentialManagement io.schelm.api.KafkaCredentialManagement.PLATFORM_GENERATED
    }
}''' | "version '1'\nconfig MESSAGE: 'false', COUNT: '0'\noptionalOutput { enabled false }"
    }

    def 'YAML rejects duplicate keys and Environment input on the independent Application'() {
        given:
        File source = new File(temporary, 'invalid.yaml')
        source.setText(text, 'UTF-8')
        when:
        ModelFileLoader.load(NeutralApplication, source)
        then:
        def failure = thrown(RuntimeException)
        failureType.isInstance(failure)
        failure.message.contains(source.absolutePath)
        failure.message.contains(fact)
        where:
        text                                    | fact        | failureType
        "version: '1'\nversion: '2'\n"          | 'duplicate' | IllegalArgumentException
        "version: '1'\nenvironment: {}\n"       | '/environment' | com.blackbuild.klum.ast.runtime.KlumModelException
    }
}
