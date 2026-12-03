// SPDX-License-Identifier: Apache-2.0
package designprobe

import java.time.Duration
import org.yaml.snakeyaml.Yaml

/** Executable design assertions, deliberately independent of Schelm publication. */
final class Probe {
    static void main(String[] args) {
        assert Runtime.version().feature() == 21
        File root = new File(args[0])
        File evidence = new File(args[1])
        evidence.mkdirs()
        new File(evidence, 'host-classpath.txt').text = System.getProperty('java.class.path')
        List<String> keys = ['orders', 'results', 'cancellations', 'audit', 'retries']
        int renders = 0
        new GroovyClassLoader(Probe.classLoader).withCloseable { loader ->
            Projection local = (Projection) new GroovyShell(loader).evaluate(new File(root, 'fixtures/report.projection.groovy'))
            assert local.class.name == 'LocalReport'
            assert local.class != CompiledReport
            [0, 1, 5].each { count ->
                ['test', 'prod'].each { environment ->
                    Map topics = new LinkedHashMap()
                    keys.take(count).eachWithIndex { key, index -> topics[key] = [partitions: index + 3] }
                    Map app = [name: 'order', version: '1.2.0', timeout: Duration.ofSeconds(30), topics: topics]
                    Map env = [name: environment, registryBasePath: 'registry.example/team']
                    String original = [app, env].toString()
                    Result compiled = new CompiledReport().project(app, env)
                    Result adhoc = local.project(app, env)
                    assert compiled.data == adhoc.data
                    assert compiled.comments == adhoc.comments
                    ['compiled': compiled, 'adhoc': adhoc].each { mode, result ->
                        ReportContract.validate(result)
                        String structural = FixtureFrontends.structured(result)
                        String text = FixtureFrontends.text(result, new File(root, 'fixtures/report.yaml.gsp'))
                        Map expected = expectedDocument(count, environment, keys)
                        [structured: structural, text: text].each { frontend, output ->
                            Map parsed = (Map) new Yaml().load(output)
                            assert parsed == expected
                            assert parsed.spec.production instanceof Boolean
                            assert parsed.spec.attempts instanceof Integer
                            assert parsed.spec.containsKey('description') && parsed.spec.description == null
                            assert parsed.spec.marker == '001'
                            assert parsed.spec.note == 'first\nsecond\n'
                            assert parsed.spec.topics.size() == count
                            assert parsed.spec.topics.collect { it.key } == keys.take(count)
                            assert parsed.metadata.labels.keySet().toList() == ['app.kubernetes.io/name', 'deployment.example/environment']
                            assert output.endsWith('\n')
                            assert output.readLines().count { it.trim() == '---' } == 1
                            checkComments(output, keys.take(count))
                            new File(evidence, "${mode}-${frontend}-${environment}-${count}.yaml").text = output
                            renders++
                        }
                        assert structural == FixtureFrontends.structured(result)
                        assert text == FixtureFrontends.text(result, new File(root, 'fixtures/report.yaml.gsp'))
                        failure('UnsupportedOperationException') { result.data.features.emptyList.add('mutation') }
                        failure('UnsupportedOperationException') { result.data.features.attempts = 7 }
                        failure('UnsupportedOperationException') { result.data.topics.add([:]) }
                        if (count > 0) failure('UnsupportedOperationException') { result.data.topics[0].partitions = 9 }
                    }
                    assert original == [app, env].toString()
                    assert app.topics.is(topics)
                    if (count > 0) {
                        topics.orders.partitions = 99
                        assert compiled.data.topics[0].partitions == 3
                        assert adhoc.data.topics[0].partitions == 3
                    }
                }
            }

            Map validApp = [name: 'order', version: '1.2.0', timeout: Duration.ofSeconds(30), topics: [:]]
            Map validEnv = [name: 'test', registryBasePath: 'registry.example/team']
            Result valid = local.project(validApp, validEnv)
            failure('required example/report@2, actual example/report@1') {
                ReportContract.validate(valid, new ContractRef('example/report', 2))
            }
            failure('Missing /topics') {
                ReportContract.validate(new Result(valid.contract, valid.data.findAll { k, v -> k != 'topics' }, [:]))
            }
            failure('/topics/0/partitions expected Integer') {
                ReportContract.validate(new Result(valid.contract,
                    valid.data + [topics: [[key: 'orders', name: 'test-order-orders', partitions: '3']]], [:]))
            }
            failure('Explicit conversion required') { new Result(valid.contract, [bad: Duration.ofSeconds(30)], [:]) }
            [compiled: new CompiledReport(), adhoc: local].each { mode, projection ->
                Map badApp = validApp + [topics: [orders: [partitions: 3], results: [partitions: 4], cancellations: [partitions: 0]]]
                String error = failure('key=cancellations') { projection.project(badApp, [name: 'prod']) }
                assert error.contains('/topics/2/partitions')
                assert error.contains('/messaging/topics/cancellations/partitions')
                assert error.contains('Environment(prod)')
                assert error.contains('loop topics[2]')
                String fileName = mode == 'compiled' ? 'CompiledReport.groovy' : 'report.projection.groovy'
                assert error =~ /${java.util.regex.Pattern.quote(fileName)}:[1-9][0-9]*/
                new File(evidence, "$mode-diagnostic.txt").text = error + '\n'
            }
        }
        assert renders == 24
        println "PASS: $renders render combinations; fixed contract validation, comments, conversion diagnostics, deterministic output and input/result isolation"
    }

    private static Map expectedDocument(int count, String env, List<String> keys) {
        // Oracle built from fixture constants, not the projection or either frontend.
        Map spec = [image: 'registry.example/team/order:1.2.0', timeout: 'PT30S', production: env == 'prod',
            mode: env == 'prod' ? 'managed' : 'preview']
        if (env == 'prod') spec.approval = count >= 5 ? 'platform' : 'application'
        spec.putAll([enabled: false, attempts: 0, description: null, emptyMap: [:], emptyList: [], marker: '001', note: 'first\nsecond\n'])
        spec.topics = keys.take(count).withIndex().collect { key, index ->
            [key: key, name: "$env-order-$key".toString(), partitions: index + 3]
        }
        spec.routes = [service: [[name: 'http', headers: ['x.env': env]]]]
        [apiVersion: 'examples.schelm/v1', kind: 'RenderReport', metadata: [name: 'order',
            labels: ['app.kubernetes.io/name': 'order', 'deployment.example/environment': env]], spec: spec]
    }

    private static void checkComments(String output, List<String> keys) {
        List<String> actual = output.readLines().findAll { it.contains('#') }.collect { it.substring(it.indexOf('#')).trim() }
        List<String> expected = ['# Deployment report for order']
        keys.each { key -> expected.addAll(["# Topic $key".toString(), "# partitions for $key".toString()]) }
        assert actual == expected
        assert output.readLines().findAll { it != '---' }.first() == '# Deployment report for order'
        keys.eachWithIndex { key, index ->
            assert output.readLines().any { it.trim() == "partitions: ${index + 3} # partitions for $key" }
        }
        assert !output.contains('Ordinary checkout-local')
    }

    private static String failure(String expected, Closure<?> operation) {
        try { operation.call() }
        catch (Exception ex) {
            String message = "${ex.class.simpleName}: ${ex.message}"
            assert message.contains(expected)
            return message
        }
        throw new AssertionError("Expected failure containing $expected")
    }
}
