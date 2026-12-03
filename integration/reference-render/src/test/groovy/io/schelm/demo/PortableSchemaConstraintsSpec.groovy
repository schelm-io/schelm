// SPDX-License-Identifier: Apache-2.0
package io.schelm.demo

import groovy.json.JsonSlurper
import spock.lang.Specification

import java.util.jar.JarFile

/** The consumer sees constraints from published Schema binaries, with no source substitution. */
class PortableSchemaConstraintsSpec extends Specification {
    def 'Ops schema projects percentage bounds without implying required input presence'() {
        given:
        Map document = schema('operator', 'io.schelm.ops.OpsEnvironment')
        Map root = resolve(document, document)
        Map classes = resolve(document, root.get('properties').resourceClasses)
        Map definition = resolve(document, classes.additionalProperties)
        Map policy = resolve(document, definition.get('properties').jvm)

        expect:
        ['initialRamPercentage','maxRamPercentage'].every { field ->
            numericBound(policy.get('properties')[field], 'minimum') == 0 && numericBound(policy.get('properties')[field], 'maximum') == 100 &&
                !(policy.get('required', []) as List).contains(field)
        }
    }

    def 'topic bounds are projected while Java whitespace validation stays descriptive'() {
        given:
        Map worker = schema('worker', 'io.schelm.worker.WorkerApplication')
        Map services = resolve(worker, resolve(worker, worker).get('properties').services)
        Map messaging = resolve(worker, services.get('properties').messaging)
        Map topic = resolve(worker, messaging.get('properties').jobs)
        Map ops = schema('operator', 'io.schelm.ops.OpsEnvironment')
        Map deployments = resolve(ops, resolve(ops, ops).get('properties').kafkaDeployments)
        Map deployment = resolve(ops, deployments.additionalProperties)

        expect:
        numericBound(topic.get('properties').partitions, 'minimum') == 1
        !deployment.get('properties').userName.containsKey('pattern')
        deployment.get('properties').userName.description.contains('javaWhitespace')
        deployment.get('properties').userName.description.contains('userName must not be blank')
        !resolve(worker, worker).get('properties').containsKey('environment')
        !services.get('properties').containsKey('environment')
    }

    def 'filename-keyed files have public body schemas alongside self-contained schemas'() {
        given:
        Map standalone = schema('operator', 'io.schelm.ops.OpsEnvironment')
        Map body = schema('operator', 'io.schelm.ops.OpsEnvironment.builder-body')
        Map deploymentBody = resolve(body, resolve(body, body).get('properties').kafkaDeployments)
        Map deployment = resolve(body, deploymentBody.additionalProperties)
        Map secret = resolve(body, deployment.get('properties').credentialSecret)

        expect:
        resolve(standalone, standalone).required.contains('name')
        !resolve(body, body).get('properties').containsKey('name')
        !deployment.get('properties').containsKey('applicationId')
        secret.get('properties').containsKey('key')
    }

    // Bean bounds conjoin with the base Java numeric range through allOf.
    private static Number numericBound(Map node, String keyword) {
        List<Number> bounds = []
        if (node.containsKey(keyword)) bounds.add(node[keyword] as Number)
        (node.get('allOf', []) as List<Map>).each { part ->
            Number bound = numericBound(part, keyword)
            if (bound != null) bounds.add(bound)
        }
        if (bounds.isEmpty()) return null
        keyword == 'minimum' ? bounds.max() : bounds.min()
    }

    // JsonSlurper Maps expose an object 'properties' property on Groovy 5;
    // schema members above deliberately use Map.get('properties').
    private static Map schema(String packageName, String type) {
        new JarFile(new File(System.getProperty('schelm.package.' + packageName))).withCloseable { jar ->
            def entry = jar.getJarEntry('META-INF/schelm/json-schema/' + type + '.schema.json')
            assert entry != null
            jar.getInputStream(entry).withCloseable { new JsonSlurper().parse(it) as Map }
        }
    }

    private static Map resolve(Map document, Map node) {
        while (node.containsKey('$ref')) {
            String pointer = URLDecoder.decode(node['$ref'].toString().substring(2), 'UTF-8')
            node = document
            pointer.split('/').each { token -> node = node[token.replace('~1','/').replace('~0','~')] as Map }
        }
        node
    }
}
