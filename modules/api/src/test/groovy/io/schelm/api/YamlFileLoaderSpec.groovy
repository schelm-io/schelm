// SPDX-License-Identifier: Apache-2.0
package io.schelm.api

import spock.lang.Specification
import spock.lang.TempDir

/** File parsing and construction-key behavior independent of cross-module relationship admission. */
class YamlFileLoaderSpec extends Specification {
    @TempDir File directory

    def 'a keyed YAML root obtains its key from the selected file and retains ordinary nested key data'() {
        given:
        File source = file('worker-client.yml', '''
userName: worker-client
credentialSecret:
  name: existing-credentials
  key: password
''')

        when:
        def model = ModelFileLoader.load(KafkaDeploymentInput, source)

        then:
        model.applicationId == 'worker-client'
        model.credentialSecret.name == 'existing-credentials'
        model.credentialSecret.key == 'password'
    }

    def 'YAML context and ordinary closure overrides configure one root before completion'() {
        given:
        File source = file('client.yaml', 'consumerGroupName: consumers\n')

        when:
        def model = ModelFileLoader.load(KafkaDeploymentInput, source, [userName: 'context-client']) {
            userName 'override-client'
        }

        then:
        model.applicationId == 'client'
        model.userName == 'override-client'
        model.consumerGroupName == 'consumers'
    }

    def 'Groovy input retains its recipe and override behavior through the same loader'() {
        given:
        File source = file('facts.groovy', "clusterName 'from-file'\n")

        when:
        def facts = ModelFileLoader.load(KafkaFacts, source, [bootstrapServers: 'from-context']) {
            clusterName 'from-override'
        }

        then:
        facts.clusterName == 'from-override'
        facts.bootstrapServers == 'from-context'
    }

    private File file(String name, String text) {
        File source = new File(directory, name)
        source.text = text
        source
    }
}
