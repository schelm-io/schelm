// SPDX-License-Identifier: Apache-2.0
package designprobe

/** Ordinary precompiled implementation of the fixture contract. */
final class CompiledReport implements Projection {
    @Override
    Result project(Map app, Map env) {
        List<Map> topics = []
        app.topics.eachWithIndex { key, source, index ->
            topics.add(new TopicView(key, "${env.name}-${app.name}-$key".toString(),
                Helpers.partitions(source.partitions, key, index, env.name)).asData())
        }
        Map data = [
            name: app.name, environment: env.name,
            image: "${env.registryBasePath}/${app.name}:${app.version}".toString(),
            timeout: app.timeout.toString(), production: env.name == 'prod',
            labels: ['app.kubernetes.io/name': app.name, 'deployment.example/environment': env.name],
            topics: topics, features: Helpers.features()
        ]
        new Result(ReportContract.REF, data, Helpers.comments(app.name, topics))
    }
}
