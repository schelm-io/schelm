// SPDX-License-Identifier: Apache-2.0
package io.schelm.api

import com.blackbuild.klum.ast.*
import spock.lang.Specification
import spock.lang.TempDir

/** One trusted root uses ordinary construction, including Supplier fields and explicit naming. */
class TypedEnvironmentInputSpec extends Specification {
    @TempDir File temporary

    def 'a complete stage uses the explicit key with Groovy and YAML'() {
        given:
        File source = new File(temporary, 'arbitrary-name.' + extension)
        source.text = text

        when:
        def selected = ModelFileLoader.loadKeyed(SupplierEnvironment, source, 'prod', SupplierEnvironment.classLoader)

        then:
        selected.name == 'prod'
        selected.supplier.region == 'west'
        selected.messaging.topicNaming.nameFor(selected, selected.messaging, null, 'sync-service', 'deadLetter') == 'sync.DLT'
        selected.messaging.topicNaming.nameFor(selected, selected.messaging, null, 'api-service', 'deadLetter') == 'api.DLT'

        where:
        extension | text
        'yaml' | '''supplier: {region: west}
messaging:
  applicationTopicNaming:
    sync-service: {deadLetter: sync.DLT}
    api-service: {deadLetter: api.DLT}
'''
        'groovy' | '''supplier { region 'west' }
messaging { applicationTopicNaming(['sync-service': [deadLetter: 'sync.DLT'], 'api-service': [deadLetter: 'api.DLT']]) }
'''
    }

    def 'trusted Supplier helper selects a custom concrete strategy from YAML'() {
        given:
        File source = new File(temporary, 'custom.yaml')
        source.text = 'messaging: {supplierTopicNaming: neutral}'

        when:
        def selected = ModelFileLoader.loadKeyed(SupplierEnvironment, source, 'prod', SupplierEnvironment.classLoader)

        then:
        selected.messaging.topicNaming instanceof SupplierNaming
        selected.messaging.topicNaming.nameFor(selected, selected.messaging, null, 'sync-service', 'deadLetter') == 'neutral.sync-service.deadLetter'
    }

}

@DSL class SupplierSection { @Required String region }
@DSL class SupplierEnvironment extends Environment { SupplierSection supplier; SupplierKafkaFacts messaging }
@DSL class SupplierKafkaFacts extends KafkaFacts {
    @Builder.Method void supplierTopicNaming(String prefix) {
        topicNaming = null
        topicNaming(SupplierNaming.Create) { namespace prefix }
    }
}
@DSL class SupplierNaming extends NamingStrategy {
    @Required String namespace
    @Override String nameFor(Environment environment, KafkaFacts facts, KafkaTopic topic, String applicationId, String logicalName) {
        "$namespace.$applicationId.$logicalName"
    }
}
