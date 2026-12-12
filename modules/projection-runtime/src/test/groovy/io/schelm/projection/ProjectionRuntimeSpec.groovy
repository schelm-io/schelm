// SPDX-License-Identifier: Apache-2.0
package io.schelm.projection

import spock.lang.Specification

class ProjectionRuntimeSpec extends Specification {

    def 'list snapshot fixes membership and order while sharing the original elements'() {
        given:
        def first = new Object()
        def second = new Object()
        def source = [second, null, first, second]

        when:
        def snapshot = ProjectionLists.snapshot(source)
        source.clear()

        then:
        snapshot.size() == 4
        snapshot[0].is(second)
        snapshot[1] == null
        snapshot[2].is(first)
        snapshot[3].is(second)

        when:
        snapshot.add(first)

        then:
        thrown(UnsupportedOperationException)
    }

    def 'list projection visits donors in order and keeps duplicate children'() {
        given:
        def source = ['b', 'a', 'b']
        def visited = []
        def child = new Object()

        when:
        def result = ProjectionLists.project(source, 'topics', String) { String donor ->
            visited.add(donor)
            child
        }
        source.clear()

        then:
        visited == ['b', 'a', 'b']
        result.size() == 3
        result.every { it.is(child) }

        when:
        result.set(0, new Object())

        then:
        thrown(UnsupportedOperationException)
    }

    def 'list projection rejects #description with the authored field and index'() {
        when:
        ProjectionLists.project(source, 'topics', String) { String donor -> donor }

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == "topics: ${message}"
        failure.cause?.class == cause

        where:
        description | source      | message                                | cause
        'null list' | null        | 'selected list is null'                | null
        'null item' | ['a', null] | 'null donor at index 1'                | null
        'wrong type' | ['a', 1]    | 'child construction failed at index 1' | ClassCastException
    }

    def 'list projection preserves the factory exception and stops after the failing donor'() {
        given:
        def problem = new IllegalStateException('factory failed')
        def visited = []

        when:
        ProjectionLists.project(['a', 'b', 'c'], 'topics', String) { String donor ->
            visited.add(donor)
            if (donor == 'b') throw problem
            donor
        }

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'topics: child construction failed at index 1'
        failure.cause.is(problem)
        visited == ['a', 'b']
    }

    def 'map mappers see the documented arguments in entry order'() {
        given:
        def first = new Object()
        def second = new Object()
        def source = [west: first, east: second]
        def visited = []

        when:
        def byValue = ProjectionMaps.mapValues(source, 'routes', String) { value ->
            visited.add(value)
            value
        }
        def byKeyValue = ProjectionMaps.mapKeyValue(source, 'routes', String) { String key, Object value ->
            visited.add([key, value])
            key.toUpperCase(Locale.ROOT)
        }
        def byEntry = ProjectionMaps.mapEntries(source, 'routes', String) { Map.Entry entry ->
            visited.add(entry)
            entry.value.is(first) ? null : entry.value
        }
        source.clear()

        then:
        visited[0].is(first)
        visited[1].is(second)
        visited[2] == ['west', first]
        visited[3] == ['east', second]
        visited[4..5]*.key == ['west', 'east']
        visited[4..5]*.value == [first, second]
        byValue.keySet().toList() == ['west', 'east']
        byValue.west.is(first)
        byValue.east.is(second)
        byKeyValue.values().toList() == ['WEST', 'EAST']
        byEntry.containsKey('west')
        byEntry.west == null
        byEntry.east.is(second)

        when:
        byEntry.entrySet().first().setValue(first)

        then:
        thrown(UnsupportedOperationException)
    }

    def 'map child projection preserves the key and passes the original donor to the factory'() {
        given:
        def key = new Object()
        def donor = new Object()
        def child = new Object()
        def visited = []

        when:
        def result = ProjectionMaps.project([(key): donor], 'routes', Object, Object) { Object value ->
            visited.add(value)
            child
        }

        then:
        visited.size() == 1
        visited.first().is(donor)
        result.keySet().first().is(key)
        result[key].is(child)
    }

    def 'map projection rejects #description with entry context'() {
        when:
        ProjectionMaps.project(source, 'routes', String, String) { String donor -> donor }

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == "routes: ${message}"
        failure.cause?.class == cause

        where:
        description | source                           | message                                | cause
        'null map'  | null                             | 'selected map is null'                 | null
        'null key'  | [west: 'a', (null): 'b']          | 'null key at entry 1'                  | null
        'null donor' | [west: 'a', east: null]           | 'null donor at entry 1'                | null
        'wrong key' | [west: 'a', (1): 'b']             | 'key type mismatch at entry 1'         | ClassCastException
        'wrong donor' | [west: 'a', east: 1]            | 'child construction failed at entry 1' | ClassCastException
    }

    def 'map projection detects equal keys from an identity map'() {
        given:
        def source = new IdentityHashMap<String, String>()
        source.put(new String('west'), 'a')
        source.put(new String('west'), 'b')

        when:
        ProjectionMaps.mapValues(source, 'routes', String) { String value -> value }

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'routes: key collision at entry 1'
    }

    def 'map operations propagate mapper failures while child construction adds entry context'() {
        given:
        def problem = new IllegalStateException('operation failed')
        def source = [west: 'a']

        when:
        ProjectionMaps.mapKeyValue(source, 'routes', String) { key, value -> throw problem }

        then:
        def mapperFailure = thrown(IllegalStateException)
        mapperFailure.is(problem)

        when:
        ProjectionMaps.project(source, 'routes', String, String) { donor -> throw problem }

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'routes: child construction failed at entry 0'
        failure.cause.is(problem)
    }

    def 'set projection preserves encounter order and child identity in an immutable snapshot'() {
        given:
        def source = ['west', 'east'] as LinkedHashSet
        def visited = []
        def children = [west: new Object(), east: new Object()]

        when:
        def result = ProjectionSets.project(source, 'routes', String) { String donor ->
            visited.add(donor)
            children[donor]
        }
        source.clear()

        then:
        visited == ['west', 'east']
        result.toList()[0].is(children.west)
        result.toList()[1].is(children.east)

        when:
        result.remove(children.west)

        then:
        thrown(UnsupportedOperationException)
    }

    def 'set projection rejects #description with encounter position'() {
        when:
        ProjectionSets.project(source, 'routes', String) { String donor -> donor.toLowerCase(Locale.ROOT) }

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == "routes: ${message}"
        failure.cause?.class == cause

        where:
        description | source                          | message                                | cause
        'null set'  | null                            | 'selected set is null'                 | null
        'null donor' | ['a', null] as LinkedHashSet     | 'null donor at index 1'                | null
        'wrong type' | ['a', 1] as LinkedHashSet        | 'child construction failed at index 1' | ClassCastException
        'equal children' | ['A', 'a'] as LinkedHashSet | 'equal projected element at index 1'   | null
    }

    def 'apply passes through selected values and operation results including null'() {
        given:
        def donor = new Object()
        def result = new Object()
        def visited = []

        expect:
        ProjectionApply.apply(donor) { value ->
            visited.add(value)
            result
        }.is(result)
        ProjectionApply.applyTyped(null) { Object value ->
            visited.add(value)
            null
        } == null
        visited.size() == 2
        visited[0].is(donor)
        visited[1] == null
    }

    def 'apply preserves the original operation exception for both entry points'() {
        given:
        def problem = new IllegalArgumentException('operation failed')
        Closure operation = { value -> throw problem }

        when:
        ProjectionApply.apply('a', operation)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.is(problem)

        when:
        ProjectionApply.applyTyped('a', operation)

        then:
        def typedFailure = thrown(IllegalArgumentException)
        typedFailure.is(problem)
    }

    def 'forwarding preserves receiver identity and includes the failed step or member'() {
        given:
        def receiver = new Object()
        def problem = new IllegalStateException('receiver failed')

        expect:
        ProjectionForwarding.requireReceiver(receiver, 'route.endpoint').is(receiver)
        def failure = ProjectionForwarding.failed('describe', problem)
        failure.message == 'Forwarding describe failed'
        failure.cause.is(problem)

        when:
        ProjectionForwarding.requireReceiver(null, 'route.endpoint')

        then:
        def missing = thrown(IllegalStateException)
        missing.message == 'route.endpoint is null'
        missing.cause == null
    }
}
