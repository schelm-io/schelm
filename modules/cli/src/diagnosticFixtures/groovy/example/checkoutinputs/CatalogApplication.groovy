// SPDX-License-Identifier: Apache-2.0
package example.checkoutinputs

import com.blackbuild.klum.ast.*
import com.blackbuild.klum.ast.layer3.AutoCreate
import io.schelm.api.*
import jakarta.validation.constraints.Min

/** Neutral compiled Package boundary fixture; no generator/adopter-specific format or names. */
@DSL class TopicDeclaration {
    @Key String name
    @Required @Struct.Required @Min(1L) Integer partitions
    Boolean enabled = true
    @Validate void enabledIsNotNull() { assert enabled != null }
}
@DSL class TopicCatalog {
    @Struct.Required Map<String, TopicDeclaration> entries
}
@DSL class CatalogTopic extends KafkaTopic { @Key String name }
@DSL class CatalogKafka extends Kafka {
    @Field(members='entry') Map<String, CatalogTopic> entries
    @Override Map<String, KafkaTopic> getTopics() { Collections.unmodifiableMap(new LinkedHashMap<String, KafkaTopic>(entries)) }
}
@DSL class CatalogEnvironment extends Environment { KafkaFacts messaging }
@DSL class CatalogEnvironments implements EnvironmentDefinition { Map<String, CatalogEnvironment> environments }
@DSL class CatalogApplication extends Application {
    @Required @Field(FieldType.LINK) CatalogEnvironment environment
    @Required @Field(FieldType.LINK) TopicCatalog topicCatalog
    @Field(FieldType.LINK) TopicCatalog extraCatalog
    @Required @Field(FieldType.PROTECTED) CatalogKafka messaging
    @AutoCreate void importTopics() {
        assert messaging == null : 'messaging already supplied'
        def catalog = topicCatalog
        def selectedFacts = environment.messaging
        messaging {
            facts selectedFacts
            catalog.entries.each { name, item ->
                if (item.enabled == true) entry(name, partitions:item.partitions,
                    management:KafkaTopicManagement.MANAGED, pattern:KafkaTopicPattern.LITERAL, access:KafkaTopicAccess.READ)
            }
        }
    }
}
@DSL class OwnedInputApplication extends Application { TopicCatalog topicCatalog }
@DSL class WrongInputApplication extends Application { @Field(FieldType.LINK) CatalogEnvironment topicCatalog }
@DSL class DefaultInputApplication extends Application {
    @Field(FieldType.LINK) TopicCatalog fallback
    @Default(field='fallback') @Field(FieldType.LINK) TopicCatalog topicCatalog
}
@DSL class KeyedCatalog { @Key String name }
class PlainData {}
