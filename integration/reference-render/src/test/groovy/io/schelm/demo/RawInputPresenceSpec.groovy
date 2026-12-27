// SPDX-License-Identifier: Apache-2.0
package io.schelm.demo

import io.schelm.api.ModelFileLoader
import io.schelm.order.OrderApplication
import com.blackbuild.klum.ast.runtime.KlumBuilder
import groovy.json.JsonSlurper
import spock.lang.Specification
import spock.lang.TempDir

import java.time.Duration
import java.util.jar.JarFile

class RawInputPresenceSpec extends Specification {
    @TempDir File directory

    def 'published application schemas require authored values and omit injected context'() {
        given:
        Map order = root('order', 'io.schelm.order.OrderApplication')
        Map worker = root('worker', 'io.schelm.worker.WorkerApplication')

        expect:
        order.required == ['config', 'version']
        worker.required == ['version']
        !order.required.contains('workload')
        !order.get('properties').containsKey('environment')
        !worker.get('properties').containsKey('environment')
    }

    def 'FromStruct still accepts omitted schema-required fields supplied by the ordinary overlay'() {
        given:
        File source = new File(directory, 'application.yaml')
        source.text = 'workload: {replicas: 2}\n'
        def selected = ReferenceInputs.orderEnvironments(ReferenceInputs.sharedEnvironments()).environments.test

        when:
        def application = ModelFileLoader.load(OrderApplication, source, [:]) {
            version 'overlay-version'
            config { reservationTimeout Duration.ofSeconds(30); maximumOrderSize 100 }
        }

        then:
        application.version == 'overlay-version'
        application.config.maximumOrderSize == 100
        !application.hasProperty('environment')
        ReferenceInputs.prepare('order', selected, application).view().messaging.facts.is(selected.messaging)
    }

    def 'active Builder application does not enforce JSON Schema input presence'() {
        given:
        def selected = ReferenceInputs.orderEnvironments(ReferenceInputs.sharedEnvironments()).environments.test

        when:
        def application = OrderApplication.Create.With {
            version 'groovy-version'
            workload { replicas 2 }
            config { reservationTimeout Duration.ofSeconds(30); maximumOrderSize 100 }
            (delegate as KlumBuilder).applyStruct([:], 'empty-body.yaml')
        }

        then:
        application.version == 'groovy-version'
        application.config.reservationTimeout == Duration.ofSeconds(30)
        !application.hasProperty('environment')
    }

    private static Map root(String packageName, String type) {
        new JarFile(new File(System.getProperty('schelm.package.' + packageName))).withCloseable { jar ->
            Map document = jar.getInputStream(jar.getJarEntry('META-INF/schelm/json-schema/' + type + '.schema.json')).withCloseable {
                new JsonSlurper().parse(it) as Map
            }
            Map node = document
            while (node.containsKey('$ref')) {
                String pointer = URLDecoder.decode(node['$ref'].toString().substring(2), 'UTF-8')
                node = document
                pointer.split('/').each { token -> node = node[token.replace('~1', '/').replace('~0', '~')] as Map }
            }
            node
        }
    }
}
