// SPDX-License-Identifier: Apache-2.0
import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Field
import com.blackbuild.klum.ast.FieldType
import com.blackbuild.klum.ast.runtime.KlumObjectSupport
import io.schelm.api.*
import io.schelm.binding.Provides

/** Separately compiled Schema author and ordinary Java consumer share the published contract. */
class DomainConsumer {
    static void main(String[] args) {
        def selected = KafkaFacts.Create.With { templateTopicNaming '{application}-{topic}' }
        def source = ConsumerGroup.Create.With {
            messaging {}
        }
        def app = ConsumerApplication.Create.With { version '1'; supplier { linked source.messaging } }
        def provenance = KlumObjectSupport.of(source.messaging).constructionPath
        ApiRendererConsumer.verifyDomains(app, source.messaging)
        assert KlumObjectSupport.of(source.messaging).constructionPath == provenance
        assert KafkaNames.resolve(source.messaging, ConsumerEnvironment.Create.With('test') {}, selected, 'consumer') == [audit: 'consumer-audit']
        def database = ConsumerPostgres.Create.With(host: 'pg.consumer', keys: ['consumer.database', 'alias'])
        def inventory = FactInventory.collect('inventory/primary.database.yaml', [FactEntry.model('primary', database, [])])
        def environment = ModelFileLoader.fromMap(ConsumerEnvironment, [:], 'stages/test.yaml', 'test', [externalFacts: inventory])
        BindingConsumer.verify(environment, database)
        ApiRendererConsumer.main(args)
        println 'Published DomainProvider Schema/Java consumer passed'
    }
}
@DSL
class ConsumerKafka extends Kafka {
    @KafkaTopicDefaults(partitions = 3) WriteOnlyTopic audit
}
@DSL
class ConsumerGroup extends DomainProvider {
    ConsumerKafka messaging
}
@DSL
class ConsumerExposure extends DomainProvider {
    @Field(FieldType.LINK) ConsumerKafka linked
    @Override
    <T extends Domain> Map<String, T> getAllDomains(Class<T> type) {
        type.isInstance(linked) ? [messaging: linked, alias: linked] as Map<String, T> : [:]
    }
}
@DSL
class ConsumerApplication extends Application {
    ConsumerExposure supplier
}

@DSL
class ConsumerEnvironment extends Environment {}


@DSL
@Provides(type = PostgresFacts, from = 'keys')
class ConsumerPostgres extends PostgresFacts {
    List<String> keys
}
