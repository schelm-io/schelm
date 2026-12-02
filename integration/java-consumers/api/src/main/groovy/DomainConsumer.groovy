// SPDX-License-Identifier: Apache-2.0
import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Field
import com.blackbuild.klum.ast.FieldType
import com.blackbuild.klum.ast.runtime.KlumObjectSupport
import io.schelm.api.*

/** Separately compiled Schema author and ordinary Java consumer share the published contract. */
class DomainConsumer {
    static void main(String[] args) {
        def selected = KafkaFacts.Create.With { templateTopicNaming '{application}-{topic}' }
        def source = ConsumerGroup.Create.With {
            messaging { facts selected }
        }
        def app = ConsumerApplication.Create.With { version '1'; supplier { linked source.messaging } }
        def provenance = KlumObjectSupport.of(source.messaging).constructionPath
        ApiRendererConsumer.verifyDomains(app, source.messaging)
        assert KlumObjectSupport.of(source.messaging).constructionPath == provenance
        assert source.messaging.resolveTopicNames(ConsumerEnvironment.Create.With('test') {}, 'consumer') == [audit: 'consumer-audit']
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
