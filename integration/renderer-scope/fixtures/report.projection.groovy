// SPDX-License-Identifier: Apache-2.0
import designprobe.*
import java.time.Duration

// Ordinary checkout-local definition. GroovyShell compiles a real class at runtime.
// No consumer Gradle invocation or generated files are required to load this file.
class LocalReport implements Projection {
    String iso(Duration value) { value.toString() }

    Result project(Map app, Map env) {
        List<Map> topics = []
        app.topics.eachWithIndex { key, source, index ->
            topics.add(new TopicView(key, "${env.name}-${app.name}-$key".toString(),
                Helpers.partitions(source.partitions, key, index, env.name)).asData())
        }
        Map data = [
            name: app.name, environment: env.name,
            image: "${env.registryBasePath}/${app.name}:${app.version}".toString(),
            timeout: iso(app.timeout), production: env.name == 'prod',
            labels: ['app.kubernetes.io/name': app.name, 'deployment.example/environment': env.name],
            topics: topics, features: Helpers.features()
        ]
        new Result(ReportContract.REF, data, Helpers.comments(app.name, topics))
    }
}
return new LocalReport()
