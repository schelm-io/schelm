// SPDX-License-Identifier: Apache-2.0
package playground

import childmodel.KafkaEndpoint
import childmodel.PublishedRoute
import childmodel.TopicDonor
import example.DeliveryModel
import example.DeliveryRoute
import example.LiveEndpoint
import example.RetryInput
import example.RetryProjection
import example.WrappedDelivery
import io.schelm.projection.Donor
import io.schelm.projection.Forward
import io.schelm.projection.Canvas

import java.time.Duration

class PlaygroundProbe {
    static void main(String[] args) {
        borrowAndCompute()
        mapAndFilter()
        inlineProject()
        CatalogProjectionProbe.verify()
        OperationViewsProbe.verify()
        DefaultCanvasProbe.verify()
        TypedTopicCanvasProbe.verify()
        contextualRoutes()
        forwardAndInitialize()
        println 'Projection Playground authoring comparisons passed.'
    }

    private static void borrowAndCompute() {
        def input = new Inputs(host: 'broker', options: new MutableOptions())
        def annotated = new BorrowedSettings(input)
        def manual = new ManualSettings(input)
        assert annotated.host == manual.host
        assert annotated.options.is(input.options) && manual.options.is(input.options)
        assert annotated.topics.is(input.topics) && manual.topics.is(input.topics)
        input.host = 'new broker'
        input.options.enabled = true
        input.topics.add(new Topic(name: 'events'))
        assert annotated.host == 'broker' && manual.host == 'broker'
        assert annotated.options.enabled && manual.options.enabled
        assert annotated.topics*.name == ['events'] && manual.topics*.name == ['events']
        assert new InlineRetry(input).delay == Duration.ZERO
        input.retrySeconds = 3
        assert new InlineRetry(input).delay == new RetryWithHelper(input).delay
        assert new RetryWithHelper(input).delay == new ManualRetry(input).delay
    }

    private static void mapAndFilter() {
        def first = new Topic(name: 'events', selected: true)
        def skipped = new Topic(name: 'internal')
        def last = new Topic(name: 'archive', selected: true)
        List<Topic> topics = [last, skipped, first, last]
        def input = new Inputs(topics: topics)
        def selected = new WithTypedHelpers(input)
        assert input.topicReads == 2 && first.nameReads == 1 && last.nameReads == 2
        def owned = new WithOwnedMapping(input)
        assert input.topicReads == 4 && first.nameReads == 2 && last.nameReads == 4
        def manual = new ManualCollections(input)
        assert input.topicReads == 5 && first.nameReads == 3 && last.nameReads == 6
        def manualOwned = new ManualOwnedCollections(input)
        assert input.topicReads == 6 && first.nameReads == 4 && last.nameReads == 8
        assert selected.names == ['archive', 'internal', 'events', 'archive']
        assert owned.names == selected.names && manual.names == selected.names
        assert manualOwned.names == owned.names
        [selected, owned, manual, manualOwned].each {
            assert !it.filtered.is(topics)
            assert it.filtered[0].is(last) && it.filtered[1].is(first) && it.filtered[2].is(last)
        }
        def empty = new WithOwnedMapping(new Inputs())
        assert empty.names.empty && empty.filtered.empty
        def noneSelected = new WithOwnedMapping(new Inputs(topics: [skipped]))
        assert noneSelected.names == ['internal'] && noneSelected.filtered.empty
        topics.clear()
        assert selected.filtered.size() == 3 && owned.filtered.size() == 3
        first.name = 'changed'
        assert owned.filtered[1].name == 'changed' && owned.names[2] == 'events'
        requireUnmodifiable(owned.names)
        requireUnmodifiable(owned.filtered)
        requireUnmodifiable(manualOwned.names)
        requireUnmodifiable(manualOwned.filtered)
        selected.filtered.clear()
        assert owned.filtered.size() == 3
    }

    private static void inlineProject() {
        def first = new Topic(name: 'events', selected: true)
        def last = new Topic(name: 'internal')
        List<Topic> topics = [first, last, first]
        def source = new Inputs(host: 'broker', topics: topics)
        def view = new InlineProjection(source)
        assert source.topicReads == 5
        assert first.nameReads == 6 && last.nameReads == 2
        assert view.borrowed.is(topics)
        assert view.names == ['events', 'internal', 'events']
        assert view.selectedNames == ['events', 'events']
        assert view.qualifiedNames == ['events:broker', 'internal:broker', 'events:broker']
        assert view.filtered[0].is(first) && view.filtered[1].is(first)
        requireUnmodifiable(view.names)
        requireUnmodifiable(view.filtered)
        requireUnmodifiable(view.selectedNames)
        requireUnmodifiable(view.qualifiedNames)
        topics.clear()
        assert view.borrowed.empty && view.names.size() == 3 && view.filtered.size() == 2
        first.name = 'changed'
        assert view.filtered[0].name == 'changed' && view.names[0] == 'events'
        def empty = new InlineProjection(new Inputs())
        assert empty.names.empty && empty.filtered.empty && empty.selectedNames.empty && empty.qualifiedNames.empty
    }

    private static void contextualRoutes() {
        def item = new TopicDonor(physicalName: 'events')
        def fallback = new TopicDonor(physicalName: 'fallback')
        def endpoint = new KafkaEndpoint(host: 'broker')
        def inputs = new RouteInputs(topics: [item, item], primary: item, endpoint: endpoint, fallback: fallback)
        def generated = new ContextualRoutes(inputs)
        def manual = new ManualRoutes(inputs)
        assert generated.routes.size() == manual.routes.size()
        [generated, manual].each {
            assert !it.routes[0].is(it.routes[1])
            assert !it.primary.is(it.routes[0])
            assert it.primary.destination.is(item) && it.primary.origin.is(fallback)
            assert it.routes[0].destination.is(item) && it.routes[0].origin.is(fallback)
            assert it.routes[0].kafka.is(endpoint)
            requireUnmodifiable(it.routes)
        }

        // Positional calls can still swap two arguments of the same type.
        def swapped = new PublishedRoute(fallback, endpoint, item)
        assert swapped.destination.is(fallback) && swapped.origin.is(item)
    }

    private static void forwardAndInitialize() {
        def oldEndpoint = new LiveEndpoint(host: 'original')
        def model = new DeliveryModel(label: 'original', route: new DeliveryRoute(endpoint: oldEndpoint))
        def wrapped = new WrappedDelivery(model)
        def live = new LiveDelivery(model)
        def manual = new ManualDelivery(model)
        def captured = new CapturedDelivery(model)
        model.route = new DeliveryRoute(endpoint: new LiveEndpoint(host: 'replacement'))
        assert manual.host == 'replacement' && wrapped.host == manual.host && live.host == manual.host
        assert captured.host == 'original'
        manual.renameLabel('manual')
        assert wrapped.label == 'manual' && live.label == 'manual'
        live.renameLabel('forwarded')
        assert manual.label == 'forwarded' && wrapped.label == 'forwarded'
        assert wrapped.borrowedEndpoint.is(oldEndpoint)

        def input = new RetryInput(retryDelaySeconds: 3, endpoint: oldEndpoint)
        def hook = new RetryProjection(input)
        def baseline = ManualRetryPair.from(input)
        assert [hook.initialDelay, hook.maxDelay] == [baseline.initialDelay, baseline.maxDelay]
        assert input.calls == 2
    }

    private static void requireUnmodifiable(List<?> values) {
        try {
            values.clear()
        } catch (UnsupportedOperationException expected) {
            return
        }
        throw new AssertionError('expected unmodifiable membership')
    }
}

@Canvas
class LiveDelivery {
    @Donor DeliveryModel donor
    @Forward(value = { donor }, members = ['label', 'renameLabel']) private DeliveryModel root
    @Forward(value = { donor.route.endpoint }, members = ['host']) private LiveEndpoint endpoint
}

class ManualDelivery {
    private final DeliveryModel donor

    ManualDelivery(DeliveryModel donor) {
        this.donor = donor
    }

    String getHost() { donor.route.endpoint.host }
    String getLabel() { donor.label }
    void renameLabel(String value) { donor.renameLabel(value) }
}

class ManualRetryPair {
    final Duration initialDelay
    final Duration maxDelay

    private ManualRetryPair(Duration initialDelay, Duration maxDelay) {
        this.initialDelay = initialDelay
        this.maxDelay = maxDelay
    }

    static ManualRetryPair from(RetryInput input) {
        Duration initial = Duration.ofSeconds(input.retryDelaySeconds)
        def window = input.retryWindow(initial, input.endpoint.host)
        Duration first = window.initial()
        new ManualRetryPair(first, window.maximum(first))
    }
}

class CapturedDelivery {
    @Delegate(includes = ['getHost'])
    private final LiveEndpoint endpoint

    CapturedDelivery(DeliveryModel donor) {
        this.endpoint = donor.route.endpoint
    }
}
