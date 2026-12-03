// SPDX-License-Identifier: Apache-2.0
package io.schelm.api

import com.blackbuild.klum.ast.*
import spock.lang.Specification
import spock.lang.TempDir

/** One trusted root uses ordinary construction, including Supplier fields and explicit naming. */
class TypedEnvironmentInputSpec extends Specification {
    @TempDir File temporary

    def 'one typed definition accepts Groovy and YAML without losing Supplier fields'() {
        given:
        File source = new File(temporary, 'platform.' + extension)
        source.text = text

        when:
        def definition = ModelFileLoader.load(SupplierEnvironments, source)
        def selected = definition.environments.prod

        then:
        selected.supplier.region == 'west'
        selected.messaging.topicNaming.nameFor(selected, selected.messaging, null, 'sync-service', 'deadLetter') == 'sync.DLT'
        selected.messaging.topicNaming.nameFor(selected, selected.messaging, null, 'api-service', 'deadLetter') == 'api.DLT'

        where:
        extension | text
        'yaml' | '''environments:
  prod:
    supplier: {region: west}
    messaging:
      applicationTopicNaming:
        sync-service: {deadLetter: sync.DLT}
        api-service: {deadLetter: api.DLT}
'''
        'groovy' | '''environment('prod') {
  supplier { region 'west' }
  messaging { applicationTopicNaming(['sync-service': [deadLetter: 'sync.DLT'], 'api-service': [deadLetter: 'api.DLT']]) }
}'''
    }

    def 'trusted Supplier helper selects a custom concrete strategy from YAML'() {
        given:
        File source = new File(temporary, 'custom.yaml')
        source.text = 'environments: {prod: {messaging: {supplierTopicNaming: neutral}}}'

        when:
        def selected = ModelFileLoader.load(SupplierEnvironments, source).environments.prod

        then:
        selected.messaging.topicNaming instanceof SupplierNaming
        selected.messaging.topicNaming.nameFor(selected, selected.messaging, null, 'sync-service', 'deadLetter') == 'neutral.sync-service.deadLetter'
    }

    def 'deliberate composition retains source identity and copies before typed overlays'() {
        given:
        def base = SupplierEnvironments.Create.With { environment('prod') { supplier { region 'west' } } }
        File source = new File(temporary, 'overrides.yaml')
        source.text = 'environments: {prod: {supplier: {region: east}}}'

        when:
        def composed = ModelFileLoader.composeEnvironments(SupplierOverrides, base, source)

        then:
        composed.sourceEnvironments.is(base)
        composed.environments.prod.supplier.region == 'east'
        base.environments.prod.supplier.region == 'west'
        !composed.environments.prod.is(base.environments.prod)
    }
}

@DSL class SupplierSection { @Required String region }
@DSL class SupplierEnvironment extends Environment { SupplierSection supplier; SupplierKafkaFacts messaging }
@DSL class SupplierEnvironments implements EnvironmentDefinition { Map<String, SupplierEnvironment> environments }
@DSL class SupplierOverrides implements EnvironmentDefinition {
    @Required @Field(FieldType.LINK) EnvironmentDefinition sourceEnvironments
    Map<String, SupplierEnvironment> environments
}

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
