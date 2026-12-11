// SPDX-License-Identifier: Apache-2.0
package example

import childmodel.PublishedTopic

import java.lang.reflect.Modifier
import java.time.Duration

class ProjectionProbe {
    static void main(String[] args) {
        def database = new Database(host: 'db')
        def topics = new Topics(prefix: 'orders-')
        def source = new Resolved('orders', database, topics)
        def app = new AppConfig(source)
        def baseline = Handwritten.from(source)
        def explicit = new ExplicitFinalConfig(source)

        assert app.resolved.is(source)
        assert app.name == baseline.name && app.name == 'orders'
        assert app.database.is(database) && app.database.is(baseline.database)
        assert app.messaging.prefix == baseline.messaging.prefix && app.messaging.prefix == 'orders-'
        assert !app.messaging.is(new AppConfig(source).messaging)
        def boundTopics = MessagingConfig.getDeclaredField('topics')
        assert Modifier.isFinal(boundTopics.modifiers)
        assert Modifier.isPrivate(boundTopics.modifiers)
        assert !MessagingConfig.methods*.name.contains('getTopics')
        assert !MessagingConfig.methods*.name.contains('setTopics')
        assert new MessagingConfig(topics).prefix == 'orders-'
        assert boundTopics.trySetAccessible() && boundTopics.get(app.messaging).is(topics)
        assert explicit.resolved.is(source) && explicit.name == app.name
        assert explicit.ordinaryFinal == 'ordinary'
        assert Modifier.isFinal(ExplicitFinalConfig.getDeclaredField('ordinaryFinal').modifiers)

        verifyAccessors(AppConfig, Resolved, [resolved: Resolved, name: String, database: Database, messaging: MessagingConfig])
        verifyAccessors(MessagingConfig, Topics, [prefix: String])
        verifyAccessors(ExplicitFinalConfig, Resolved, [resolved: Resolved, name: String])
        [app, explicit].each {
            assert !Modifier.isFinal(it.class.getDeclaredField('localNote').modifiers)
            it.localNote = 'editable'
            assert it.localNote == 'editable'
        }

        assert source.database.is(database) && source.topics.is(topics)
        app.database.host = 'borrowed'
        assert source.database.host == 'borrowed'

        assert ProjectionProbe.classLoader.getResource('io/schelm/projection/Donor.class')
        assert !ProjectionProbe.classLoader.getResource('io/schelm/projection/compiler/CanvasTransform.class')
        assert !ProjectionProbe.classLoader.getResource('com/blackbuild/klum/cast/KlumCastValidated.class')
        verifyAccessors(TopicListConfig, TopicCatalog, [resolved: TopicCatalog, topics: List, borrowedTopics: List])
        verifyAccessors(TopicConfig, ResolvedTopic, [topic: ResolvedTopic, name: String])
        assert TopicListConfig.getMethod('getTopics').genericReturnType.actualTypeArguments.toList() == [TopicConfig]
        assert TopicListConfig.getMethod('getBorrowedTopics').genericReturnType.actualTypeArguments.toList() == [ResolvedTopic]
        TopicListProbe.verify()
        verifyAccessors(TopicMapConfig, TopicMapCatalog, [resolved: TopicMapCatalog, topics: Map, borrowedTopics: Map])
        assert TopicMapConfig.getMethod('getTopics').genericReturnType.actualTypeArguments.toList() == [TopicKey, TopicConfig]
        assert TopicMapConfig.getMethod('getBorrowedTopics').genericReturnType.actualTypeArguments.toList() == [TopicKey, ResolvedTopic]
        TopicMapProbe.verify()
        verifyAccessors(CollectionVariants, CollectionSources, [
                source: CollectionSources, plain: Set, sorted: Set, navigable: Set, modes: Set,
                sortedEntries: Map, navigableEntries: Map,
                borrowedPlain: Set, borrowedSorted: SortedSet, borrowedNavigable: NavigableSet,
                borrowedModes: EnumSet, borrowedSortedEntries: SortedMap, borrowedNavigableEntries: NavigableMap
        ])
        assert CollectionVariants.getMethod('getSorted').genericReturnType.actualTypeArguments.toList() == [TopicConfig]
        assert CollectionVariants.getMethod('getNavigableEntries').genericReturnType.actualTypeArguments.toList() == [TopicKey, TopicConfig]
        CollectionVariantsProbe.verify()
        assert !ProjectionProbe.classLoader.getResource('io/schelm/projection/compiler/WrapDelegateAdapter.class')
        assert !ProjectionProbe.classLoader.getResource('com/blackbuild/klum/wrap/Wrap.class')
        assert !ProjectionProbe.classLoader.getResource('com/blackbuild/klum/wrap/ast/KlumWrapTransformation.class')
        verifyAccessors(WrappedDelivery, DeliveryModel, [donor: DeliveryModel, capturedLabel: String,
                                                        borrowedEndpoint: LiveEndpoint, snapshot: EndpointSnapshot])
        WrapProbe.verify()
        verifyAccessors(BinaryParent, PublishedInputs, [source: PublishedInputs, single: PublishedTopic,
                                                       list: List, set: Set, map: Map])
        BinaryChildProbe.verify()
        MultiDonorProbe.verify()
        ComposedDonorProbe.verify()
        CollectionDonorProbe.verify()

        ComputedSelectorProbe.verify()
        verifyAccessors(RetryProjection, RetryInput, [input: RetryInput, configuredDelay: Duration,
                        endpoint: EndpointSnapshot, initialDelay: Duration, maxDelay: Duration])
        RetryProbe.verify()
        verifyDynamicDispatch(database, topics)
        println 'Projection, forwarding, binary-child, multi-donor, computed selector and construction hook checks passed on compiler-free runtime.'
    }

    private static void verifyDynamicDispatch(Database database, Topics topics) {
        Resolved.metaClass.getName = { -> 'intercepted name' }
        Resolved.metaClass.labelForRender = { -> 'runtime label' }
        try {
            def app = new AppConfig(new Resolved('original', database, topics))
            assert app.name == 'intercepted name'
            assert app.renderLabel() == 'runtime label'
        } finally {
            GroovySystem.metaClassRegistry.removeMetaClass(Resolved)
        }
    }

    private static void verifyAccessors(Class type, Class donor, Map<String, Class> slots) {
        assert type.constructors*.parameterTypes*.toList() == [[donor]]
        slots.each { name, slotType ->
            def field = type.getDeclaredField(name)
            assert Modifier.isPrivate(field.modifiers) && Modifier.isFinal(field.modifiers)
            assert field.type == slotType
            assert type.getMethod("get${name.capitalize()}").returnType == slotType
            assert !type.methods*.name.contains("set${name.capitalize()}".toString())
        }
    }
}
