// SPDX-License-Identifier: Apache-2.0
package designprobe

import groovy.transform.Immutable

/** Design-only contracts; no Schelm API dependency or publication. */
@Immutable
class ContractRef {
    String id
    int revision
}

@Immutable
class TopicView {
    String key
    String name
    int partitions

    Map asData() { [key: key, name: name, partitions: partitions] }
}

interface Projection {
    Result project(Map application, Map environment)
}

final class Result {
    final ContractRef contract
    final Map data
    final Map comments

    Result(ContractRef contract, Map data, Map comments) {
        this.contract = contract
        this.data = (Map) freeze(data)
        this.comments = (Map) freeze(comments)
    }

    private static Object freeze(Object value) {
        if (value instanceof Map) {
            Map copy = new LinkedHashMap()
            value.each { key, entry ->
                if (!(key instanceof String)) throw new IllegalArgumentException('String data keys required')
                copy[key] = freeze(entry)
            }
            return Collections.unmodifiableMap(copy)
        }
        if (value instanceof List) return Collections.unmodifiableList(value.collect { freeze(it) })
        if (value == null || value instanceof String || value instanceof Boolean || value instanceof Integer) return value
        throw new IllegalArgumentException("Explicit conversion required for ${value.class.name}")
    }
}

final class ReportContract {
    static final ContractRef REF = new ContractRef('example/report', 1)

    static void validate(Result result, ContractRef required = REF) {
        if (result.contract != required) {
            throw new IllegalArgumentException("Contract: required ${required.id}@${required.revision}, actual ${result.contract.id}@${result.contract.revision}")
        }
        Map d = result.data
        fields(d, ['name', 'environment', 'image', 'timeout', 'production', 'labels', 'topics', 'features'], '')
        ['name', 'environment', 'image', 'timeout'].each { type(d[it], String, "/$it") }
        type(d.production, Boolean, '/production')
        type(d.labels, Map, '/labels')
        d.labels.each { key, value -> type(value, String, "/labels/${key}") }
        type(d.topics, List, '/topics')
        d.topics.eachWithIndex { topic, index ->
            String path = "/topics/$index"
            fields(topic, ['key', 'name', 'partitions'], path)
            type(topic.key, String, "$path/key")
            type(topic.name, String, "$path/name")
            type(topic.partitions, Integer, "$path/partitions")
        }
        fields(d.features, ['enabled', 'attempts', 'description', 'emptyMap', 'emptyList', 'marker', 'note'], '/features')
        [enabled: Boolean, attempts: Integer, emptyMap: Map, emptyList: List, marker: String, note: String].each { key, expected ->
            type(d.features[key], expected, "/features/$key")
        }
        d.features.emptyMap.each { key, value -> type(value, String, "/features/emptyMap/$key") }
        d.features.emptyList.eachWithIndex { value, index -> type(value, String, "/features/emptyList/$index") }
        if (d.features.description != null) type(d.features.description, String, '/features/description')
    }

    private static void fields(Object value, List<String> names, String path) {
        type(value, Map, path)
        names.each { if (!value.containsKey(it)) throw new IllegalArgumentException("Missing $path/$it") }
        if (value.keySet() != names.toSet()) throw new IllegalArgumentException("Unexpected fields at $path")
    }

    private static void type(Object value, Class expected, String path) {
        if (!expected.isInstance(value)) throw new IllegalArgumentException("$path expected ${expected.simpleName}, actual ${value == null ? 'null' : value.getClass().simpleName}")
    }
}

final class Helpers {
    static int partitions(Integer value, String key, int index, String environment) {
        if (value == null || value <= 0) {
            // Explicit fixture instrumentation, not a generated DSL source-map implementation.
            StackTraceElement span = new Throwable().stackTrace.find {
                it.fileName in ['CompiledReport.groovy', 'report.projection.groovy']
            }
            throw new IllegalArgumentException("${span?.fileName}:${span?.lineNumber} -> /topics/$index/partitions; " +
                "Application(order) /messaging/topics/$key/partitions; Environment($environment); " +
                "loop topics[$index], key=$key; helper partitions: positive integer required")
        }
        value
    }

    static Map comments(String name, List<Map> topics) {
        Map result = ['/': [before: "Deployment report for $name".toString()]]
        topics.eachWithIndex { topic, index ->
            result["/topics/$index".toString()] = [before: "Topic ${topic.key}".toString()]
            result["/topics/$index/partitions".toString()] = [inline: "partitions for ${topic.key}".toString()]
        }
        result
    }

    static Map features() {
        [enabled: false, attempts: 0, description: null, emptyMap: [:], emptyList: [], marker: '001', note: 'first\nsecond\n']
    }
}
