// SPDX-License-Identifier: Apache-2.0
package io.schelm.supplier

import io.schelm.api.ModelFileLoader
import io.schelm.testing.ModelFixtures
import spock.lang.*

class ModelFixturesSpec extends Specification {
    @TempDir File temporary

    def 'classpath text Map and File preserve defaults and selected Environment identity'() {
        given:
        def environments = ModelFixtures.yamlResource(SupplierEnvironments, getClass().classLoader,
            'author/environments.yaml', null)
        def selected = environments.environments.test
        assert selected != null // The author selects the contract's exact Environment.
        Map input = [version: '1', config: [MESSAGE: 'Grüße', COUNT: '0'], optionalOutput: [enabled: false]]
        String text = getClass().classLoader.getResource('author/application.yaml').getText('UTF-8')
        File source = new File(temporary, 'neutral.yaml')
        source.setText(text, 'UTF-8')
        when:
        def models = [
            ModelFixtures.yamlResource(NeutralApplication, getClass().classLoader, 'author/application.yaml', null, [environment: selected]),
            ModelFileLoader.loadYaml(NeutralApplication, text, 'author/application.yaml', null, [environment: selected]),
            ModelFileLoader.fromMap(NeutralApplication, input, 'explicit-map', null, [environment: selected]),
            ModelFileLoader.load(NeutralApplication, source, [environment: selected])]
        then:
        models.every {
            it.environment.is(selected) && it.messaging.facts.is(selected.messaging) &&
                it.config == input.config && !it.optionalOutput.enabled && it.messaging.deadLetter.partitions == 1
        }
        (0..<models.size()).every { left ->
            ((left + 1)..<models.size()).every { right -> !models[left].is(models[right]) }
        }
        input == [version: '1', config: [MESSAGE: 'Grüße', COUNT: '0'], optionalOutput: [enabled: false]]
        when:
        models[0].version = 'mutated'
        then:
        thrown(RuntimeException)
        models*.version == ['1', '1', '1', '1']
    }

    def 'missing resource and invalid source retain honest identities'() {
        when:
        ModelFixtures.yamlResource(NeutralApplication, getClass().classLoader, 'author/missing.yaml', null)
        then:
        def missing = thrown(IllegalArgumentException)
        missing.message.contains('author/missing.yaml')
        when:
        ModelFileLoader.loadYaml(NeutralApplication, 'version: [not-a-string]', 'resource:/authored.yaml', null,
            [environment: AuthorModels.environment()])
        then:
        RuntimeException invalid = thrown()
        invalid.message.contains('resource:/authored.yaml')
    }
}
