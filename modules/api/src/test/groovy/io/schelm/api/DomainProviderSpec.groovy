// SPDX-License-Identifier: Apache-2.0
package io.schelm.api

import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Field
import com.blackbuild.klum.ast.FieldType
import com.blackbuild.klum.ast.layer3.AutoCreate
import com.blackbuild.klum.ast.Owner
import com.blackbuild.klum.ast.runtime.KlumObjectSupport
import spock.lang.Specification

class DomainProviderSpec extends Specification {
    def 'default views expose typed direct leaves and delegate repeated names under local mounts'() {
        given:
        def root = QueryApplication.Create.With {
            version '1'
            local { label 'root' }
            beta { messaging { label 'b' } }
            alpha { messaging { label 'a' }; other { label 'other' } }
            helper { buried { label 'hidden' } }
        }

        expect:
        !(root instanceof Domain)
        root.domains.keySet() == ['local'] as Set
        root.domainProviders.keySet() == ['alpha', 'beta'] as Set
        root.getAllDomains(QueryLeaf).keySet().toList() == ['local', 'alpha/messaging', 'alpha/other', 'beta/messaging']
        root.getAllDomains(SpecialLeaf).keySet() == ['alpha/messaging', 'beta/messaging'] as Set
        root.getAllDomains(Kafka).isEmpty()
        root.getAllDomains(QueryLeaf)['alpha/messaging'].is(root.alpha.messaging)
        root.getAllDomains(Domain).size() == 4
    }

    def 'optional direct Provider and Domain members do not contribute null results'() {
        given:
        def root = QueryApplication.Create.With { version '1'; local {} }

        expect:
        root.getAllDomains(QueryLeaf).keySet() == ['local'] as Set
        root.domainProviders.isEmpty()
        QueryApplication.Create.With { version '1' }.getAllDomains(Domain).isEmpty()
    }

    def 'child override controls hidden placeholders selected grandchildren linked leaves and aliases'() {
        given:
        def original = QueryGroup.Create.With { messaging { label 'external' } }
        def root = ExposureApplication.Create.With {
            version '1'
            mounted {
                placeholder { label 'hidden' }
                helper { buried { label 'selected' }; omitted { label 'hidden' } }
                linked original.messaging
            }
        }
        def leaf = original.messaging
        def before = KlumObjectSupport.of(leaf)
        String construction = before.constructionPath
        String model = before.modelPath

        when:
        def domains = root.getAllDomains(QueryLeaf)

        then:
        domains.keySet().toList() == ['mounted/alias', 'mounted/public', 'mounted/selected/deep']
        domains['mounted/alias'].is(leaf)
        domains['mounted/public'].is(leaf)
        domains['mounted/selected/deep'].is(root.mounted.helper.buried)
        leaf.parentGroup.is(original)
        KlumObjectSupport.of(leaf).constructionPath == construction
        KlumObjectSupport.of(leaf).modelPath == model
        !domains.values().any { it.is(root.mounted.placeholder) || it.is(root.mounted.helper.omitted) }
        root.getAllDomains(SpecialLeaf).keySet() == ['mounted/alias', 'mounted/public'] as Set

        when:
        domains['new'] = leaf

        then:
        thrown(UnsupportedOperationException)
    }

    def 'multiple nested Kafka Domains bind explicit Facts independently of their virtual names'() {
        given:
        def selected = QueryEnvironment.Create.With('test') {
            primary { clusterName 'one'; templateTopicNaming '{cluster}-{application}-{topic}' }
            secondary { clusterName 'two'; templateTopicNaming '{cluster}-{application}-{topic}' }
        }
        def app = MultiKafkaApplication.Create.With {
            version '1'
            environment selected
            backend { messaging { events { partitions 7 } } }
        }
        def supplier = app.audit.messaging
        def backend = app.backend.messaging
        def before = KlumObjectSupport.of(supplier).modelPath

        expect:
        app.getAllDomains(Kafka).keySet().toList() == ['audit/messaging', 'backend/messaging']
        app.getAllDomains(QueryKafka).values().toList() == [supplier, backend]
        supplier.facts.is(selected.primary)
        backend.facts.is(selected.secondary)
        supplier.resolveTopicNames(selected, 'app') == [events: 'one-app-events']
        backend.resolveTopicNames(selected, 'app') == [events: 'two-app-events']
        supplier.events.partitions == 3
        backend.events.partitions == 7

        when: 'a Domain is exposed under a different virtual name'
        def renamed = KafkaExposureApplication.Create.With {
            version '1'
            publicView { linked supplier }
        }

        then: 'renaming the virtual namespace does not change binding, ownership or physical names'
        renamed.getAllDomains(Kafka).keySet() == ['publicView/new-name'] as Set
        renamed.getAllDomains(Kafka)['publicView/new-name'].is(supplier)
        supplier.facts.is(selected.primary)
        supplier.resolveTopicNames(selected, 'app') == [events: 'one-app-events']
        KlumObjectSupport.of(supplier).modelPath == before
    }

    def 'Model restructuring can preserve the same exposed namespace'() {
        given:
        def direct = QueryGroup.Create.With { messaging { label 'contract' } }
        def moved = RelocatedGroup.Create.With { nested { messaging { label 'contract' } } }
        def first = ExposureApplication.Create.With {
            version '1'; mounted { linked direct.messaging; helper {} }
        }
        def second = ExposureApplication.Create.With {
            version '1'; mounted { linked moved.nested.messaging; helper {} }
        }

        expect:
        first.getAllDomains(SpecialLeaf).keySet() == second.getAllDomains(SpecialLeaf).keySet()
        first.getAllDomains(SpecialLeaf)['mounted/public'].label == 'contract'
        second.getAllDomains(SpecialLeaf)['mounted/public'].label == 'contract'
        KlumObjectSupport.of(direct.messaging).modelPath != KlumObjectSupport.of(moved.nested.messaging).modelPath
    }

    def 'a child cannot escape the parent mount with path #invalid'() {
        given:
        def root = BadApplication.Create.With { version '1'; mounted { resultPath invalid; leaf {} } }

        when:
        root.getAllDomains(Domain)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message.contains('Invalid relative Domain path')

        where:
        invalid << ['/absolute', '../sibling', 'nested/../sibling', './leaf', '', 'a//b', 'a/', 'a\\b', null]
    }

    def 'duplicate composed paths fail even when the original leaf is identical'() {
        given:
        def root = DuplicateApplication.Create.With { version '1'; mounted { messaging {} } }

        when:
        root.getAllDomains(QueryLeaf)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message.contains("Duplicate Domain path 'mounted/messaging'")
    }

    def 'mixed Domain types still collide in the shared namespace'() {
        given:
        def root = MixedDuplicateApplication.Create.With {
            version '1'
            local {}
            mounted { messaging {} }
        }

        expect: 'each filtered query only encounters its own type'
        root.getAllDomains(OtherQueryLeaf)['mounted/messaging'].is(root.local)
        root.getAllDomains(SpecialLeaf)['mounted/messaging'].is(root.mounted.messaging)

        when: 'the broad query sees both incompatible assignments to one path'
        root.getAllDomains(Domain)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message.contains("Duplicate Domain path 'mounted/messaging'")
    }

    def 'narrow typed exposure is the identity-preserving filter of the broad namespace'() {
        given:
        def original = QueryGroup.Create.With { messaging {} }
        def root = ExposureApplication.Create.With {
            version '1'
            mounted {
                placeholder {}
                helper { buried {}; omitted {} }
                linked original.messaging
            }
        }
        def defaults = QueryApplication.Create.With {
            version '1'
            local {}
            alpha { messaging {} }
            unrelated {}
        }

        expect:
        [root, defaults].every { provider ->
            Map<String, Domain> all = provider.getAllDomains(Domain)
            [QueryLeaf, SpecialLeaf, OtherQueryLeaf, Kafka].every { type ->
                def expected = all.findAll { path, domain -> type.isInstance(domain) }
                def actual = provider.getAllDomains(type)
                actual.keySet() == expected.keySet() &&
                    actual.every { path, domain -> domain.is(expected[path]) }
            }
        }
    }

    def 'delegation detects an active cycle but permits the same provider under separate mounts'() {
        given:
        def child = QueryGroup.Create.With { messaging {} }
        def root = LinkedApplication.Create.With { version '1'; first child; second child }

        expect:
        root.getAllDomains(QueryLeaf).keySet().toList() == ['first/messaging', 'second/messaging']
        root.getAllDomains(QueryLeaf)['first/messaging'].is(child.messaging)

        when:
        def cycle = CyclicProvider.Create.With {}
        cycle.getAllDomains(Domain)

        then:
        thrown(IllegalArgumentException)

        and: 'the failed query does not poison subsequent queries'
        root.getAllDomains(QueryLeaf).size() == 2
    }
}

@DSL
class QueryLeaf extends Domain {
    String label
    @Owner QueryGroup parentGroup
}
@DSL
class SpecialLeaf extends QueryLeaf {}
@DSL
class QueryHelper {
    QueryLeaf buried
    QueryLeaf omitted
}
@DSL
class QueryGroup extends DomainProvider {
    SpecialLeaf messaging
    QueryLeaf other
}
@DSL
class QueryApplication extends Application {
    OtherQueryLeaf unrelated
    QueryLeaf local
    QueryGroup beta
    QueryGroup alpha
    QueryHelper helper
}
@DSL
class ExposureProvider extends DomainProvider {
    QueryLeaf placeholder
    QueryHelper helper
    @Field(FieldType.LINK) SpecialLeaf linked

    @Override
    <T extends Domain> Map<String, T> getAllDomains(Class<T> type) {
        [public: linked, alias: linked, 'selected/deep': helper.buried]
            .findAll { path, domain -> type.isInstance(domain) } as Map<String, T>
    }
}
@DSL
class ExposureApplication extends Application {
    ExposureProvider mounted
}
@DSL
class BadProvider extends DomainProvider {
    String resultPath
    QueryLeaf leaf
    @Override
    <T extends Domain> Map<String, T> getAllDomains(Class<T> type) {
        type.isInstance(leaf) ? [(resultPath): leaf] as Map<String, T> : [:]
    }
}
@DSL
class BadApplication extends Application {
    BadProvider mounted
}
@DSL
class DuplicateApplication extends Application {
    QueryGroup mounted
    @Override
    Map<String, Domain> getDomains() { ['mounted/messaging': mounted.messaging] }
}
@DSL
class LinkedApplication extends Application {
    @Field(FieldType.LINK) QueryGroup first
    @Field(FieldType.LINK) QueryGroup second
}
@DSL
class CyclicProvider extends DomainProvider {
    @Override
    Map<String, DomainProvider> getDomainProviders() { [again: this] }
}

@DSL
class QueryKafka extends Kafka {
    @KafkaTopicDefaults(partitions = 3) WriteOnlyTopic events
}
@DSL
class QueryEnvironment extends Environment {
    KafkaFacts primary
    KafkaFacts secondary
}
@DSL
class AuditGroup extends DomainProvider {
    @Owner(root = true, converter = { MultiKafkaApplication app -> app.environment })
    QueryEnvironment environment
    @FactBinding({ [primary: 'facts'] }) QueryKafka messaging
}
@DSL
class BackendGroup extends DomainProvider {
    @Owner(root = true, converter = { MultiKafkaApplication app -> app.environment })
    QueryEnvironment environment
    @FactBinding({ [secondary: 'facts'] }) QueryKafka messaging
}
@DSL
class MultiKafkaApplication extends Application {
    @Field(FieldType.LINK) QueryEnvironment environment
    @AutoCreate AuditGroup audit
    @AutoCreate BackendGroup backend
}
@DSL
class KafkaExposure extends DomainProvider {
    @Field(FieldType.LINK) QueryKafka linked
    @Override
    <T extends Domain> Map<String, T> getAllDomains(Class<T> type) {
        type.isInstance(linked) ? ['new-name': linked] as Map<String, T> : [:]
    }
}
@DSL
class KafkaExposureApplication extends Application {
    KafkaExposure publicView
}

@DSL
class RelocatedGroup {
    QueryGroup nested
}

@DSL
class OtherQueryLeaf extends Domain {}
@DSL
class MixedDuplicateApplication extends Application {
    OtherQueryLeaf local
    QueryGroup mounted
    @Override
    Map<String, Domain> getDomains() { ['mounted/messaging': local] }
}
