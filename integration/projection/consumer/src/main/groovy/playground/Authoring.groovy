// SPDX-License-Identifier: Apache-2.0
package playground

import childmodel.KafkaEndpoint
import childmodel.PublishedRoute
import childmodel.TopicDonor
import groovy.transform.CompileStatic
import io.schelm.projection.Donor
import io.schelm.projection.Project
import io.schelm.projection.Canvas
import io.schelm.projection.From

import java.time.Duration
import java.util.function.Function

class Inputs {
    String host
    MutableOptions options
    int retrySeconds
    List<Topic> topics = []
    int topicReads

    List<Topic> getTopics() {
        topicReads++
        this.@topics
    }
}

class MutableOptions {
    boolean enabled
}

class Topic {
    String name
    boolean selected
    int nameReads

    String getName() {
        nameReads++
        this.@name
    }
}

@Canvas
class BorrowedSettings {
    @Donor Inputs source
    @From({ source.host }) String host
    @From({ source.options }) MutableOptions options
    @From({ source.topics }) List<Topic> topics
}

class ManualSettings {
    final Inputs source
    final String host
    final MutableOptions options
    final List<Topic> topics

    ManualSettings(Inputs source) {
        this.source = source
        this.host = source.host
        this.options = source.options
        this.topics = source.topics
    }
}

@Canvas
class InlineRetry {
    @Donor Inputs source
    @From({ Duration.ofSeconds(source.retrySeconds) }) Duration delay
}

@Canvas
class RetryWithHelper {
    @Donor Inputs source
    @From({ RetryWithHelper.normalize(source.retrySeconds) }) Duration delay

    static Duration normalize(int seconds) {
        Duration.ofSeconds(seconds)
    }
}

class ManualRetry {
    final Inputs source
    final Duration delay

    ManualRetry(Inputs source) {
        this.source = source
        this.delay = Duration.ofSeconds(source.retrySeconds)
    }
}

@Canvas
class WithTypedHelpers {
    @Donor Inputs source
    @From({ WithTypedHelpers.namesOf(source.topics) }) List<String> names
    @From({ WithTypedHelpers.selectedFrom(source.topics) }) List<Topic> filtered

    @CompileStatic
    static List<String> namesOf(List<Topic> topics) {
        topics.collect { Topic topic -> topic.name }
    }

    @CompileStatic
    static List<Topic> selectedFrom(List<Topic> topics) {
        topics.findAll { Topic topic -> topic.selected }
    }
}

@Canvas
class WithOwnedMapping {
    @Donor Inputs source
    @From({ WithOwnedMapping.map(source.topics, Topic::getName) }) List<String> names
    @From({ Collections.unmodifiableList(WithTypedHelpers.selectedFrom(source.topics)) }) List<Topic> filtered

    @CompileStatic
    static <E, R> List<R> map(List<E> source, Function<E, R> convert) {
        List<R> values = new ArrayList<>()
        for (E element : source) values.add(convert.apply(element))
        Collections.unmodifiableList(values)
    }
}

@CompileStatic
class ManualCollections {
    final Inputs source
    final List<String> names
    final List<Topic> filtered

    ManualCollections(Inputs source) {
        this.source = source
        List<Topic> topics = source.topics
        names = topics.collect { Topic topic -> topic.name }
        filtered = topics.findAll { Topic topic -> topic.selected }
    }
}

@CompileStatic
class ManualOwnedCollections {
    final Inputs source
    final List<String> names
    final List<Topic> filtered

    ManualOwnedCollections(Inputs source) {
        this.source = source
        List<Topic> topics = source.topics
        names = Collections.unmodifiableList(topics.collect { Topic topic -> topic.name })
        filtered = Collections.unmodifiableList(topics.findAll { Topic topic -> topic.selected })
    }
}

@Canvas
class ContextualRoutes {
    @Donor RouteInputs source

    @From({ source.topics }) @Project(with = { [source.endpoint, source.fallback] })
    List<PublishedRoute> routes

    @From({ [source.primary, source.endpoint, source.fallback] }) @Project
    PublishedRoute primary
}

class ManualRoutes {
    final RouteInputs source
    final List<PublishedRoute> routes
    final PublishedRoute primary

    ManualRoutes(RouteInputs source) {
        this.source = source
        KafkaEndpoint endpoint = source.endpoint
        TopicDonor fallback = source.fallback
        routes = Collections.unmodifiableList(source.topics.collect { TopicDonor topic ->
            route(topic, endpoint, fallback)
        })
        primary = route(source.primary, source.endpoint, source.fallback)
    }

    private static PublishedRoute route(TopicDonor topic, KafkaEndpoint endpoint, TopicDonor fallback) {
        new PublishedRoute(topic, endpoint, fallback)
    }
}

class RouteInputs {
    List<TopicDonor> topics
    TopicDonor primary
    KafkaEndpoint endpoint
    TopicDonor fallback
}
