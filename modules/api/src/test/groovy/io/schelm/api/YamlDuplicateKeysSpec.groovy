// SPDX-License-Identifier: Apache-2.0
package io.schelm.api

import spock.lang.Specification
import spock.lang.TempDir

class YamlDuplicateKeysSpec extends Specification {
    @TempDir File directory

    def 'duplicate YAML #position members reject before mapping values are lost'() {
        given:
        File source = new File(directory, 'client.yaml')
        source.text = text

        when:
        ModelFileLoader.load(KafkaDeploymentInput, source)

        then:
        IllegalArgumentException failure = thrown()
        failure.message.contains(source.absolutePath)
        failure.message.contains('duplicate')

        where:
        position     | text
        'root'       | "userName: first\n'userName': second\n"
        'owned body' | "credentialSecret:\n  name: first\n  name: second\n  key: password\n"
        'data map'   | "labels:\n  team: first\n  team: second\n"
    }

    def 'duplicate input rejects before construction or any authored operation'() {
        given:
        LoaderTrace.events.clear()
        File source = new File(directory, 'input.yaml')
        source.text = 'note: first\nnote: second\n'
        def facts = KafkaFacts.Create.With(clusterName: 'selected')

        when:
        ModelFileLoader.load(LoaderInput, source, [facts: facts])

        then:
        thrown(IllegalArgumentException)
        LoaderTrace.events.empty
    }
}
