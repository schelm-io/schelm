// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli

import io.schelm.artifact.ArtifactPublisher
import groovy.json.JsonSlurper
import groovy.yaml.YamlSlurper
import spock.lang.Issue
import spock.lang.See
import spock.lang.Shared
import spock.lang.Specification
import spock.lang.Tag
import spock.lang.TempDir
import spock.lang.Unroll

import java.util.concurrent.TimeUnit
import java.nio.file.Files
import java.security.MessageDigest
import java.util.jar.JarFile
import java.util.jar.JarInputStream
import java.util.zip.ZipFile

class ExecutableJarSpec extends Specification {
    @TempDir File workingDirectory
    @Shared private final Map<String, PreviousPublication> previousPublications =
        [test: new PreviousPublication(), prod: new PreviousPublication()].asImmutable()

    @Tag('documentary')
    @Issue('https://github.com/schelm-io/schelm/issues/116')
    @See('https://github.com/schelm-io/schelm/blob/main/docs/adopter-journey/first-render.md#prepare-and-render-the-checkout')
    def 'external #application package renders #environment from an independent working directory'() {
        when:
        def result = runJar(fixture(application), environment)

        then:
        assert result.exitCode == 0 : result.stderr
        result.stdout.startsWith('---\n')
        def documents = result.stdout.split('(?m)^---$').findAll { !it.isBlank() }.collect {
            new YamlSlurper().parseText(it)
        }
        documents*.kind == ['ConfigMap'] + ['KafkaTopic'] * topics + ['KafkaUser']
        documents.every { document ->
            document.metadata.annotations.findAll { key, value -> key.startsWith('schelm.io/') } == [
                'schelm.io/deployment-id': 'acme-' + application,
                'schelm.io/managed-by': 'schelm',
                'schelm.io/package': application == 'order' ? 'order-service' : 'order-worker',
                'schelm.io/package-version': '0.1.0-SNAPSHOT',
                'schelm.io/environment': environment]
        }
        def configuration = new YamlSlurper().parseText(documents[0].data['application.yaml'])
        configuration[application].environment == environment
        configuration.spring.kafka['bootstrap-servers'] == "kafka-bootstrap.kafka-${environment}.svc:9093".toString()

        where:
        application | environment | topics
        'order'     | 'test'      | 3
        'order'     | 'prod'      | 3
        'worker'    | 'test'      | 1
        'worker'    | 'prod'      | 1
    }

    @Tag('documentary')
    @Issue('https://github.com/schelm-io/schelm/issues/147')
    @See('https://github.com/schelm-io/schelm/blob/main/modules/cli/README.md#grouping-deployments-with-scopes')
    def 'group an Orders deployment and distinguish a referenced file from a grouping scope'() {
        given:
        File checkout = resolvedOrderCheckout { it }
        File catalog = new File(checkout, 'schelm-repo.yaml')
        def ordinary = runJar(checkout, 'test', ['--output', '-'])
        def ordinaryInspection = invoke(checkout, ['ops', 'inspect', '--checkout', checkout.absolutePath,
            '-e', 'test', '--format', 'json'])
        assert ordinary.exitCode == 0 : ordinary.stderr
        assert ordinaryInspection.exitCode == 0 : ordinaryInspection.stderr
        def ordinaryReport = new JsonSlurper().parseText(ordinaryInspection.stdout)

        and:
        catalog.text = '''stages:
  test: {production: false}
operationsProjects:
  default: {project: ops.schelm.yaml}
deployments:
  acme-order: {descriptor: schelm.yaml, operationsContext: default, scope: orders}
scopes:
  fulfillment: {}
  orders: {parent: fulfillment}
'''
        def target = ['--checkout', checkout.absolutePath, '--deployment', 'acme-order']

        expect:
        invoke(checkout, ['resolve'] + target).exitCode == 0
        def grouped = invoke(checkout, ['render', '--output', '-'] + target)
        grouped.exitCode == 0
        grouped.stdout == ordinary.stdout
        def inspected = invoke(checkout, ['ops', 'inspect', '--format', 'json'] + target)
        inspected.exitCode == 0
        def groupingReport = new JsonSlurper().parseText(inspected.stdout)
        groupingReport.declaredSelection == ordinaryReport.declaredSelection
        groupingReport.scope.application.defaultsMode == 'grouping-only'
        invoke(checkout, ['render', '--output', 'published'] + target).exitCode == 0
        def publication = new File(workingDirectory, 'published/application.yaml')
        byte[] previous = publication.bytes

        when:
        new File(checkout, 'defaults').mkdir()
        new File(checkout, 'defaults/fulfillment.yaml').text = '{}\n'
        catalog.text = catalog.text.replace('fulfillment: {}', 'fulfillment: {defaults: defaults/fulfillment.yaml}')

        then:
        invoke(checkout, ['resolve'] + target).exitCode == 0
        invoke(checkout, ['ops', 'validate'] + target).exitCode == 0
        def scopedRender = invoke(checkout, ['render', '--output', '-'] + target)
        scopedRender.exitCode == 0
        scopedRender.stdout == ordinary.stdout
        invoke(checkout, ['render', '--output', 'published'] + target).exitCode == 0
        def scopedInspection = invoke(checkout, ['ops', 'inspect', '--format', 'json'] + target)
        scopedInspection.exitCode == 0
        def scopedReport = new JsonSlurper().parseText(scopedInspection.stdout)
        scopedReport.declaredSelection == ordinaryReport.declaredSelection
        scopedReport.scope.application.defaultsMode == 'active'
        scopedReport.scope.application.scopeLineage == [
            [id: 'fulfillment', defaultsFile: 'defaults/fulfillment.yaml'], [id: 'orders', defaultsFile: null]]
        publication.bytes == previous
    }

    @Tag('documentary')
    @Issue(['https://github.com/schelm-io/schelm/issues/147', 'https://github.com/schelm-io/schelm/issues/15'])
    @See(['https://github.com/schelm-io/schelm/blob/main/docs/adopter-journey/gitops-repositories.md#share-typed-application-defaults',
          'https://github.com/schelm-io/schelm/blob/main/modules/cli/README.md#fold-application-defaults'])
    def 'share an Order timeout and isolate a service override across three deployments'() {
        given: 'three separate Models and outputs using the same finished Application and Operator Packages'
        File checkout = orderCheckout { it }
        assert new File(checkout, 'schelm.yaml').delete()
        new File(checkout, 'schelm-repo.yaml').text = '''deployments:
  orders: {descriptor: workloads/orders/deployment.yaml, operationsContext: platform, scope: commerce}
  billing: {descriptor: workloads/billing/deployment.yaml, operationsContext: platform, scope: commerce}
  returns: {descriptor: workloads/returns/deployment.yaml, operationsContext: platform}
operationsProjects:
  platform: {project: ops.schelm.yaml}
scopes:
  commerce: {defaults: defaults/commerce.yaml}
stages:
  test: {production: false}
  prod: {production: true}
'''
        File defaults = new File(checkout, 'defaults/commerce.yaml')
        assert defaults.parentFile.mkdir()
        defaults.text = 'config: {reservationTimeout: PT30S, maximumOrderSize: 100}\n'
        def applications = [orders: 'config: {maximumOrderSize: 120}\n', billing: '',
            returns: 'config: {reservationTimeout: PT20S, maximumOrderSize: 80}\n']
        applications.each { service, config ->
            File workload = new File(checkout, "workloads/$service")
            assert workload.mkdirs()
            new File(workload, 'deployment.yaml').text = """deploymentId: $service
applicationPackage: {id: order-service, version: 0.1.0-SNAPSHOT, location: packages/order-package-0.1.0-SNAPSHOT.zip}
models: {application: workloads/$service/application.yaml}
render: {defaultNamespace: $service, output: published/$service}
"""
            new File(workload, 'application.yaml').text = "version: '1.4.2'\nworkload: {replicas: 2}\n$config"
            def resolved = invoke(checkout, ['resolve', '--checkout', checkout.absolutePath, '--deployment', service, '-e', 'test'])
            assert resolved.exitCode == 0 : resolved.stderr
        }

        when:
        def baseline = renderOrderDeployments(checkout, applications.keySet())
        def scopes = applications.keySet().collectEntries { service ->
            def result = invoke(checkout, ['ops', 'inspect', '--checkout', checkout.absolutePath,
                '--deployment', service, '-e', 'test', '--format', 'json'])
            assert result.exitCode == 0 : result.stderr
            [(service): new JsonSlurper().parseText(result.stdout).scope]
        }

        then:
        baseline.collectEntries { service, render -> [(service): render.settings] } ==
            [orders: ['PT30S', 120], billing: ['PT30S', 100], returns: ['PT20S', 80]]
        scopes.each { service, scope ->
            assert scope.operationsContext == 'platform'
            assert scope.application.modelFile == "workloads/$service/application.yaml"
        }
        [scopes.orders, scopes.billing].every {
            it.application.defaultsMode == 'active' &&
                it.application.scopeLineage == [[id: 'commerce', defaultsFile: 'defaults/commerce.yaml']]
        }
        scopes.returns.application.defaultsMode == 'unscoped'
        scopes.returns.application.scopeLineage == []

        when: 'the shared timeout changes in one file'
        defaults.text = 'config: {reservationTimeout: PT45S, maximumOrderSize: 100}\n'
        byte[] reusableSource = defaults.bytes
        def sharedEdit = renderOrderDeployments(checkout, applications.keySet())

        then:
        sharedEdit.orders.settings == ['PT45S', 120]
        sharedEdit.billing.settings == ['PT45S', 100]
        sharedEdit.returns.digests == baseline.returns.digests
        defaults.bytes == reusableSource

        when: 'Orders changes only its own maximum'
        new File(checkout, 'workloads/orders/application.yaml').text = '''version: '1.4.2'
workload: {replicas: 2}
config: {maximumOrderSize: 150}
'''
        def serviceEdit = renderOrderDeployments(checkout, applications.keySet())

        then:
        serviceEdit.orders.settings == ['PT45S', 150]
        serviceEdit.billing.digests == sharedEdit.billing.digests
        serviceEdit.returns.digests == sharedEdit.returns.digests
        defaults.bytes == reusableSource
    }

    private Map renderOrderDeployments(File checkout, Set<String> services) {
        services.collectEntries { service ->
            def result = invoke(checkout, ['render', '--checkout', checkout.absolutePath, '--deployment', service, '-e', 'test'])
            assert result.exitCode == 0 : result.stderr
            File publication = new File(checkout, "published/$service/test")
            def yaml = new YamlSlurper()
            def configMap = yaml.parseText(new File(publication, 'application.yaml').getText('UTF-8')
                .split('(?m)^---$').find { !it.isBlank() })
            assert configMap.kind == 'ConfigMap'
            def order = yaml.parseText(configMap.data['application.yaml']).order
            [(service): [settings: [order['reservation-timeout'], order['maximum-order-size']],
                         digests: checkoutDigests(publication)]]
        }
    }

    @Tag('documentary')
    @Issue('https://github.com/schelm-io/schelm/issues/147')
    @See('https://github.com/schelm-io/schelm/blob/main/modules/cli/README.md#grouping-deployments-with-scopes')
    @Unroll
    def 'render and inspect preserve the failure phase for #problem in #badSource'() {
        given:
        File checkout = resolvedOrderCheckout { it }
        def publication = new File(workingDirectory, 'published')
        def target = ['--checkout', checkout.absolutePath, '--deployment', 'acme-order', '-e', 'test']
        def render = ['render', '--output', publication.absolutePath] + target
        def inspect = ['ops', 'inspect', '--format', 'json'] + target
        assert invoke(checkout, render).exitCode == 0
        def previous = checkoutDigests(publication)
        File catalog = new File(checkout, 'schelm-repo.yaml')
        String scoped = '''stages:
  test: {production: false}
operationsProjects:
  default: {project: ops.schelm.yaml}
deployments:
  acme-order: {descriptor: schelm.yaml, operationsContext: default, scope: orders}
scopes:
  orders: {parent: fulfillment, defaults: orders.yml}
  fulfillment: {defaults: fulfillment.yaml}
  unrelated: {defaults: unrelated.yaml}
'''
        new File(checkout, 'fulfillment.yaml').text = '{}\n'
        new File(checkout, 'orders.yml').text = '{}\n'
        new File(checkout, 'unrelated.yaml').text = 'broken: ['
        File source = new File(checkout, badSource)
        if (problem == 'missing file') Files.delete(source.toPath())
        else if (problem == 'directory') {
            Files.delete(source.toPath())
            Files.createDirectory(source.toPath())
        } else {
            source.text = problem == 'duplicate key' ? 'options: {format: authored-first, format: authored-second}\n' :
                'options: {format: authored-first, fallback: [authored-second }\n'
        }

        expect:
        def catalogs = [scoped]
        if (declaration == 'models.application' && status == ExitStatus.MODEL)
            catalogs.add(scoped.replace(', defaults: orders.yml', '').replace('{defaults: fulfillment.yaml}', '{}'))
        catalogs.each { configuration ->
            catalog.text = configuration
            def authored = checkoutDigests(checkout)
            [render, inspect].each { command ->
                def process = invoke(checkout, command)
                def out = new ByteArrayOutputStream(), err = new ByteArrayOutputStream()
                int callable = SchelmCli.run(command as String[], new PrintStream(out), new PrintStream(err), [:])
                assert process.exitCode == status.code() : process.stderr
                assert callable == process.exitCode : err.toString('UTF-8')
                assert process.stdout.empty
                assert out.size() == 0
                [process.stderr, err.toString('UTF-8')].each { diagnostic ->
                    assert diagnostic.contains(badSource)
                    if (configuration == scoped) assert diagnostic.contains(declaration)
                    assert diagnostic.contains(status == ExitStatus.MODEL ? 'APPLICATION_MODEL' : 'MODEL_SOURCES')
                    assert !diagnostic.contains('execution is unavailable')
                    assert !diagnostic.contains('authored-first')
                    assert !diagnostic.contains('authored-second')
                    assert !diagnostic.contains('unrelated.yaml')
                    if (status == ExitStatus.MODEL)
                        assert diagnostic =~ /line=1; column=[1-9][0-9]*/
                }
            }
            assert checkoutDigests(checkout) == authored
            assert checkoutDigests(publication) == previous
        }

        where:
        [problem, status] << [
            ['duplicate key', ExitStatus.MODEL], ['invalid syntax', ExitStatus.MODEL],
            ['missing file', ExitStatus.INPUT], ['directory', ExitStatus.INPUT]
        ]
        combined:
        badSource                                        | declaration
        'fulfillment.yaml'                               | 'scopes.fulfillment.defaults'
        'orders.yml'                                     | 'scopes.orders.defaults'
        'models/application.acme-order-application.yaml' | 'models.application'
    }

    @Tag('documentary')
    @Issue('https://github.com/schelm-io/schelm/issues/147')
    @See('https://github.com/schelm-io/schelm/blob/main/modules/cli/README.md#grouping-deployments-with-scopes')
    def 'selection rejects defaults within the #area publication footprint before resolve'() {
        given:
        File checkout = resolvedOrderCheckout { it + '\n  output: published\n' }
        new File(checkout, 'sandbox.yaml').text = new File(checkout, 'schelm.yaml').text
            .replace('deploymentId: acme-order', 'deploymentId: sandbox').replace('  output: published', '  output: sandbox-output')
        new File(checkout, 'schelm-repo.yaml').text = """stages:
  test: {production: false}
operationsProjects:
  default: {project: ops.schelm.yaml}
deployments:
  acme-order: {descriptor: schelm.yaml, operationsContext: default}
  sandbox: {descriptor: sandbox.yaml, operationsContext: default, scope: sandbox}
scopes:
  sandbox: {defaults: ${source}}
"""
        def layer = new File(checkout, source)
        layer.parentFile.mkdirs()
        layer.text = '{}\n'

        when:
        def blocked = invoke(checkout, ['resolve', '--checkout', checkout.absolutePath, '--deployment', 'acme-order'])

        then:
        blocked.exitCode == ExitStatus.CONFIGURATION.code()
        blocked.stdout.empty
        blocked.stderr.contains('DESCRIPTOR')
        blocked.stderr.contains('scopes.sandbox.defaults')
        blocked.stderr.contains(source)
        blocked.stderr.contains("managed publication path ${destination}")
        layer.text == '{}\n'

        where:
        area             | destination
        'render'         | 'published/test'
        'render staging' | 'published/.test.schelm-staging'
        'render backup'  | 'published/.test.schelm-backup'
        'render base'    | 'published'
        'schemas'        | 'schemas/test/deployments/acme-order'
        'ops schemas'    | 'ops-schemas/test/deployments/acme-order'
        source = "${destination}/defaults.yaml"
    }

    def 'publication still protects another deployment defaults from an explicit render destination'() {
        given:
        File checkout = resolvedOrderCheckout { it }
        def orders = new File(checkout, 'workloads/orders/schelm.yaml')
        orders.parentFile.mkdirs()
        orders.text = new File(checkout, 'schelm.yaml').text
        def sandbox = new File(checkout, 'workloads/sandbox/schelm.yaml')
        sandbox.parentFile.mkdirs()
        sandbox.text = orders.text.replace('deploymentId: acme-order', 'deploymentId: sandbox')
        new File(checkout, 'schelm-repo.yaml').text = '''stages:
  test: {production: false}
operationsProjects:
  default: {project: ops.schelm.yaml}
deployments:
  acme-order: {descriptor: workloads/orders/schelm.yaml, operationsContext: default}
  sandbox: {descriptor: workloads/sandbox/schelm.yaml, operationsContext: default, scope: sandbox}
scopes:
  sandbox: {defaults: workloads/orders/manual-output/defaults.yaml}
'''
        def layer = new File(checkout, 'workloads/orders/manual-output/defaults.yaml')
        layer.parentFile.mkdirs()
        layer.text = '{}\n'

        when:
        def target = ['--checkout', checkout.absolutePath, '--deployment', 'acme-order']
        def blocked = invoke(checkout, ['render', '--output', layer.parent] + target)

        then:
        blocked.exitCode == ExitStatus.CONFIGURATION.code()
        blocked.stdout.empty
        blocked.stderr.contains('OUTPUT_PROTECTION')
        blocked.stderr.contains('manual-output/defaults.yaml')
        layer.text == '{}\n'
    }

    def 'packaged Worker binds and renders a configured Domain below its services Provider'() {
        given:
        File original = fixture('worker')
        File checkout = new File(workingDirectory, 'worker-checkout')
        checkout.mkdir()
        ['packages', 'models'].each { name ->
            ResolvedFixture.copyTree(new File(original, name).toPath(), new File(checkout, name).toPath())
        }
        ResolvedFixture.copyConfig(original.toPath(), checkout.toPath())
        String descriptor = new File(original, 'schelm.yaml').text
            .replaceAll('application: .*', 'application: worker.yaml')
        new File(checkout, 'schelm.yaml').text = descriptor
        ResolvedFixture.copyState(original.toPath(), checkout.toPath())
        new File(checkout, 'worker.yaml').text = new File(original,
            'models/application.acme-worker-application.yaml').text +
            '\nservices:\n  messaging:\n    jobs:\n      partitions: 3\n'

        when:
        def result = runJar(checkout, 'test')

        then:
        assert result.exitCode == 0 : result.stderr
        def rendered = documents(result.stdout)
        new YamlSlurper().parseText(rendered.find { it.kind == 'ConfigMap' }.data['application.yaml'])
            .worker.messaging.jobs.partitions == 3
        def topic = rendered.find { it.kind == 'KafkaTopic' }
        topic.spec.partitions == 3
        topic.spec.topicName == 'order-worker-jobs'
        !topic.metadata.name.contains('services')
    }

    def 'packaged renderer consumes expanded workload targets beside existing Domain projections'() {
        given:
        // The ordinary Package supplies Schema, renderer and target JAR; only authored text is local.
        File targetRoot = new File(System.getProperty('schelm.targets.root'))
        String workload = new File(targetRoot, 'integration/examples/workload.render.groovy').text
            .split('// Additional standalone fixture resources;')[0]
            .replace('String workloadName = model.name', "String workloadName = configName + '-workload'")
            .replace("String runtimeConfigName = workloadName + '-runtime'", 'String runtimeConfigName = configName')
            .replace("key 'APP_MODE'; path 'mode'", "key 'application.yaml'; path 'application.yaml'")
            .replace("entry { name 'APP_MODE'; value 'production' }",
                "entry { name 'SPRING_CONFIG_ADDITIONAL_LOCATION'; value 'file:/etc/app/application.yaml' }")
        File checkout = localOrderInputs('3-kafka-user.render.groovy') { script ->
            script + '\nString configName = io.schelm.renderer.ConfigMapProjection.runtimeName(metadata.id)\n' + workload
        }
        when:
        def result = runJar(checkout, 'test')
        then:
        assert result.exitCode == 0 : result.stderr
        def rendered = documents(result.stdout)
        rendered*.kind == ['ConfigMap','KafkaTopic','KafkaTopic','KafkaTopic','KafkaUser','Deployment','Service']
        def pod = rendered.find { it.kind == 'Deployment' }.spec.template.spec
        pod.volumes[0].configMap.name == rendered[0].metadata.name
        pod.volumes[0].configMap.items == [[key: 'application.yaml', path: 'application.yaml']]
        rendered[0].data.containsKey(pod.volumes[0].configMap.items[0].key)
        pod.containers[0].volumeMounts.find { it.name == 'config' }.subMap(['mountPath', 'readOnly']) ==
            [mountPath: '/etc/app', readOnly: true]
        pod.containers[0].env.find { it.name == 'SPRING_CONFIG_ADDITIONAL_LOCATION' }.value == 'file:/etc/app/application.yaml'
        pod.containers[0].readinessProbe.httpGet.port == 'http'
        pod.containers[0].livenessProbe.tcpSocket.port == 8080
        rendered.find { it.kind == 'Service' }.spec.ports[0].targetPort == 'http'
        and:
        writeRendered('workload', result.stdout)
    }

    def 'actual SLF4J-using renderer consumes host API without bundling a provider or duplicate API'() {
        expect:
        new ZipFile(new File(fixture('order'), 'packages/order-package-0.1.0-SNAPSHOT.zip')).withCloseable { product ->
            product.entries().toList().findAll { it.name.endsWith('.jar') }.each { member ->
                new JarInputStream(product.getInputStream(member)).withCloseable { jar ->
                    for (def entry = jar.nextJarEntry; entry != null; entry = jar.nextJarEntry) {
                        assert !entry.name.startsWith('org/slf4j/')
                        assert !entry.name.startsWith('ch/qos/logback/')
                        assert !entry.name.startsWith('META-INF/services/org.slf4j.')
                    }
                }
            }
            true
        }
        new JarFile(System.getProperty('schelm.cli.jar')).withCloseable { host ->
            host.getJarEntry('org/slf4j/LoggerFactory.class') != null
        }
    }

    def 'unknown stage fails selection without evaluating Models or emitting YAML'() {
        when:
        def result = runJar(fixture('order'), 'missing')

        then:
        result.exitCode == 3
        result.stdout.empty
        result.stderr.contains('[DESCRIPTOR]')
        result.stderr.contains('Stage is not configured')
    }

    def 'wrong package version #version safely identifies resolution failure'() {
        given:
        File checkout = orderCheckout { it.replaceFirst('version: 0.1.0-SNAPSHOT', "version: '$version'") }

        when:
        def result = resolve(checkout)

        then:
        result.exitCode == 6
        result.stdout.empty
        result.stderr.contains('[RESOLUTION]')
        !result.stderr.contains('order-service:99.0.0')

        where:
        version << ['99.0.0']
    }

    def 'invalid descriptor #problem identifies schelm.yaml without dumping values'() {
        given:
        File checkout = orderCheckout(edit)

        when:
        def result = resolve(checkout)

        then:
        result.exitCode == 3
        result.stdout.empty
        result.stderr.contains('schelm.yaml:')
        result.stderr.contains('[DESCRIPTOR]')
        result.stderr.contains(problem == 'unknown member' ? 'unknown member under models' : problem == 'missing deployment' ? 'deploymentId' : 'applicationPackage.version')
        !result.stderr.contains(new File(checkout, 'schelm.yaml').absolutePath)
        !result.stderr.contains('unexpected')

        where:
        problem            | edit                                                                 | member                       | message
        'missing deployment' | { it.replaceAll('deploymentId: .*\\n', '') } | '<root>' | '#deploymentId: must not be blank'
        'unknown member'   | { it.replace('models:\n', 'models:\n  typo: unexpected\n') }     | '/models/typo'                | 'expected an admitted entry'
        'missing version'  | { it.replaceFirst('  version: 0.1.0-SNAPSHOT\n', '') }                  | '<root>.applicationPackage'   | '#version: must not be blank'
        'numeric version'  | { it.replaceFirst('version: 0.1.0-SNAPSHOT', 'version: 99') }           | '/applicationPackage/version' | 'expected String'
        'blank version'    | { it.replaceFirst('version: 0.1.0-SNAPSHOT', "version: '  '") }         | '<root>.applicationPackage'   | '#version: must not be blank'
    }

    def '#application fixture links to the descriptor schema bundled in the executable'() {
        given:
        File checkout = fixture(application)
        String modeline = new File(checkout, 'schelm.yaml').readLines('UTF-8').first()
        String prefix = '# $schema: '

        expect:
        modeline.startsWith(prefix)
        File schema = new File(checkout, modeline.substring(prefix.length()))
        schema.isFile()
        new JarFile(System.getProperty('schelm.cli.jar')).withCloseable { archive ->
            def resource = archive.getJarEntry('META-INF/schelm/json-schema/' + schema.name)
            assert resource != null
            archive.getInputStream(resource).withCloseable { it.bytes == schema.bytes }
        }

        where:
        application << ['order', 'worker']
    }

    def '#application fixture links its YAML Models to schemas from the selected Application Package'() {
        given:
        File checkout = fixture(application)
        def descriptor = new YamlSlurper().parseText(new File(checkout, 'schelm.yaml').getText('UTF-8'))
        File packageJar = new File(checkout, descriptor.applicationPackage.location)
        String prefix = '# $schema: '

        expect:
        [descriptor.models.application].each { modelPath ->
            File model = new File(checkout, modelPath)
            String modeline = model.readLines('UTF-8').first()
            assert modeline.startsWith(prefix)
            File schema = new File(model.parentFile, modeline.substring(prefix.length()))
            assert schema.isFile()
            assert innerResource(packageJar, 'applicationJar', 'META-INF/schelm/json-schema/' + schema.name) == schema.bytes
        }


        where:
        application << ['order', 'worker']
    }

    def 'diagnostics printed by a Groovy model go to stderr'() {
        given:
        File source = new File(fixture('order'), 'models/test.environment.groovy')
        File checkout = resolvedOrderCheckout { it }
        def project = new File(checkout, 'ops.schelm.yaml')
        project.text = project.text.replace('models/test.environment.groovy', 'base.groovy')
        new File(checkout, 'base.groovy').text = source.text + "\nSystem.out.println('model-diagnostic')\n"

        when:
        def result = runJar(checkout, 'test')

        then:
        assert result.exitCode == 0 : result.stderr
        result.stdout.startsWith('---\n')
        !result.stdout.contains('model-diagnostic')
        result.stderr.contains('model-diagnostic')
    }

    def 'CLI provides infrastructure while concrete Schemas and targets belong to the products'() {
        expect:
        new JarFile(System.getProperty('schelm.cli.jar')).withCloseable { jar ->
            assert jar.getJarEntry('io/schelm/runtime/RenderRuntime.class') != null
            assert jar.getJarEntry('io/schelm/targets/yaml/TargetYamlBackend.class') != null
            assert jar.getJarEntry('io/schelm/order/OrderApplication.class') == null
            assert jar.getJarEntry('io/schelm/manifests/kubernetes/configuration/ConfigMap.class') == null
            assert jar.getJarEntry('io/schelm/manifests/base/metadata/ObjectMeta.class') == null
            assert jar.getJarEntry('io/schelm/ops/OpsEnvironment.class') == null
            true
        }
    }

    def 'Order journey preserves every expected resource and value for #environment'() {
        when:
        def current = runJar(fixture('order'), environment)

        then:
        assert current.exitCode == 0 : current.stderr
        String expected = getClass().getResource('/order/' + environment + '.yaml').getText('UTF-8')
        current.stdout == expected
        documents(current.stdout).size() == 5
        writeRendered(environment, current.stdout)
        noTemporaryInputCopies()

        where:
        environment << ['test', 'prod']
    }

    def 'directory output writes exact completed Order #environment artifact bytes and keeps stdout empty'() {
        given:
        File checkout = resolvedOrderCheckout { it }
        def snapshot = GitOpsRenderer.render(checkout, environment)
        File directory = new File(workingDirectory, 'rendered')

        when:
        def result = runJar(checkout, environment, ['--output', 'rendered'])

        then:
        assert result.exitCode == 0 : result.stderr
        result.stdout.empty
        snapshot.artifacts().each { artifact ->
            assert new File(directory, artifact.path()).bytes == artifact.content().getBytes('UTF-8')
        }
        directory.list().toList() == ['application.yaml']

        when:
        new File(directory, 'operations.txt').text = 'extra'
        new File(directory, 'application.yaml').text = 'manually edited'
        def repeated = runJar(checkout, environment, ['--output', 'rendered'])
        def stdout = runJar(checkout, environment)

        then:
        assert repeated.exitCode == 0 : repeated.stderr
        repeated.stdout.empty
        new File(directory, 'application.yaml').bytes == stdout.stdout.getBytes('UTF-8')
        !new File(directory, 'operations.txt').exists()
        noTemporaryInputCopies()

        where:
        environment << ['test', 'prod']
    }

    def 'protected output stops before resolution and preserves a resolved checkout and prepared products'() {
        given:
        File checkout = orderCheckout { it }
        byte[] descriptor = new File(checkout, 'schelm.yaml').bytes
        new File(checkout, 'rendered').mkdir()
        new File(checkout, 'rendered/application.yaml').text = 'previous complete output'

        when:
        def unresolved = [checkout, new File(checkout, '.SCHELM')].collect { selected ->
            invoke(checkout, ['render', checkout.absolutePath, '--environment', 'test', '--output', selected.absolutePath])
        }

        then:
        unresolved.every { it.exitCode == 3 && it.stdout.empty && it.stderr.contains('Output directory must not replace') }
        new File(checkout, 'schelm.yaml').bytes == descriptor
        !new File(checkout, 'locks').exists()
        !new File(checkout, '.schelm').exists()
        !new File(checkout, '.SCHELM').exists()
        new File(checkout, 'rendered/application.yaml').text == 'previous complete output'

        when:
        def resolved = resolve(checkout)
        assert resolved.exitCode == 0 : resolved.stderr
        def before = checkoutDigests(checkout)
        def rejected = [checkout, new File(checkout, '.schelm')].collect { selected ->
            invoke(checkout, ['render', checkout.absolutePath, '--environment', 'test', '--output', selected.absolutePath])
        }

        then:
        rejected.every { it.exitCode == 3 && it.stdout.empty && it.stderr.contains('Output directory must not replace') }
        checkoutDigests(checkout) == before
    }

    def 'checkout at the actual publisher #role sibling survives executable output rejection byte for byte'() {
        given:
        def outputPath = new File(workingDirectory, 'rendered').toPath()
        def planned = ArtifactPublisher.publicationPaths(outputPath)
        File checkout = (role == 'staging' ? planned.staging() : planned.backup()).toFile()
        checkout.mkdirs()
        File original = fixture('order')
        ResolvedFixture.copyConfig(original.toPath(), checkout.toPath())
        ['models', 'packages'].each { name ->
            new File(original, name).eachFileRecurse { source ->
                File destination = new File(checkout, name + '/' + new File(original, name).toPath().relativize(source.toPath()))
                if (source.directory) destination.mkdirs()
                else { destination.parentFile.mkdirs(); destination.bytes = source.bytes }
            }
        }
        File model = new File(checkout, 'models/test.environment.groovy')
        model.text = "println 'MODEL_EXECUTED'\n" + model.text
        def resolved = resolve(checkout)
        assert resolved.exitCode == 0 : resolved.stderr
        Files.createDirectories(planned.destination())
        Files.writeString(planned.destination().resolve('application.yaml'), 'previous complete output')
        def other = role == 'staging' ? planned.backup() : planned.staging()
        Files.createDirectories(other)
        Files.writeString(other.resolve('retained.txt'), 'retained publication sibling')
        def before = checkoutDigests(workingDirectory)

        when:
        def result = invoke(checkout, ['render', checkout.absolutePath, '--environment', 'test', '--output', outputPath.toString()])

        then:
        result.exitCode == 3
        result.stdout.empty
        result.stderr.contains('Output directory must not replace')
        !result.stderr.contains('Retained backup blocks publication')
        !result.stderr.contains('MODEL_EXECUTED')
        checkoutDigests(workingDirectory).findAll { path, hash -> !(path in ['stdout', 'stderr']) } ==
            before.findAll { path, hash -> !(path in ['stdout', 'stderr']) }

        where:
        role << ['staging', 'backup']
    }

    private static Map checkoutDigests(File root) {
        Files.walk(root.toPath()).withCloseable { paths ->
            paths.toList().collectEntries { path ->
                [(root.toPath().relativize(path).toString()): Files.isDirectory(path) ? 'directory'
                    : HexFormat.of().formatHex(MessageDigest.getInstance('SHA-256').digest(Files.readAllBytes(path)))]
            }
        }
    }

    def 'non-directory output path reports an ordinary error and leaves it unchanged'() {
        given:
        File output = new File(workingDirectory, 'rendered')
        output.text = 'not a directory'

        when:
        def result = runJar(fixture('order'), 'test', ['--output', 'rendered'])

        then:
        result.exitCode == 11
        result.stdout.empty
        result.stderr.contains('[OUTPUT_PREPARATION]')
        output.text == 'not a directory'
    }

    def 'explicit local Script edits participate in ConfigMap construction and diagnostics stay on stderr'() {
        given:
        File checkout = localOrderInputs('10-order.render.groovy') { script ->
            "println 'script-diagnostic'\n" + withOrderConfigEntries(script, [SCRIPT_MARKER: 'local'])
        }

        when:
        def result = runJar(checkout, 'prod')

        then:
        assert result.exitCode == 0 : result.stderr
        documents(result.stdout)[0].data.SCRIPT_MARKER == 'local'
        !result.stdout.contains('script-diagnostic')
        result.stderr.contains('script-diagnostic')
        noTemporaryInputCopies()
    }

    def 'literal String data survives real CLI ownership bundling and publication with a local line diff'() {
        given:
        Map entries = ['application.yaml': 'server:\n  port: 8080\nlogging:\n  level: INFO',
                       'notes.txt': 'First line\nSecond line\n', keep: 'trailing\n\n',
                       indented: '  nested\n    value\n', crlf: 'first\r\nsecond\r\n',
                       escaped: 'first\\nsecond']
        File checkout = localOrderInputs('10-order.render.groovy') { script ->
            withOrderConfigEntries(script, entries)
        }

        when:
        def stdout = runJar(checkout, 'test')
        def publication = runJar(checkout, 'test', ['--output', 'rendered'])
        File published = new File(workingDirectory, 'rendered/application.yaml')
        String before = published.getText('UTF-8')
        def decoded = decodeMultiline(published, entries)

        then:
        assert stdout.exitCode == 0: stdout.stderr
        assert publication.exitCode == 0: publication.stderr
        publication.stdout.empty
        before == stdout.stdout
        assert decoded.exitCode == 0: decoded.output
        documents(before).first().data.subMap(entries.keySet()) == entries
        before.contains('application.yaml: |-\n')
        before.contains('notes.txt: |\n')
        before.contains('keep: |+\n')
        before.contains('schelm.io/deployment-id: "acme-order"')
        documents(before)*.kind == ['ConfigMap', 'KafkaTopic', 'KafkaTopic', 'KafkaTopic', 'KafkaUser']

        when:
        File script = new File(checkout, 'inputs/10-order.render.groovy')
        script.setText(script.getText('UTF-8').replace('level: INFO', 'level: DEBUG'), 'UTF-8')
        def changed = runJar(checkout, 'test', ['--output', 'rendered'])
        String after = published.getText('UTF-8')
        Map expected = entries + ['application.yaml': entries['application.yaml'].replace('level: INFO', 'level: DEBUG')]
        def decodedChanged = decodeMultiline(published, expected)

        then:
        assert changed.exitCode == 0: changed.stderr
        assert decodedChanged.exitCode == 0: decodedChanged.output
        after.readLines().size() == before.readLines().size()
        List differences = (0..<before.readLines().size()).findAll { before.readLines()[it] != after.readLines()[it] }
        differences.size() == 1
        before.readLines()[differences.first()] == '      level: INFO'
        after.readLines()[differences.first()] == '      level: DEBUG'
        documents(after).first().data.subMap(expected.keySet()) == expected
        noTemporaryInputCopies()
        retainMultilineEvidence(before, after)
    }

    private static boolean retainMultilineEvidence(String before, String after) {
        File evidence = new File(System.getProperty('schelm.cli.rendered'), 'multiline')
        evidence.mkdirs()
        new File(evidence, 'before.yaml').setText(before, 'UTF-8')
        new File(evidence, 'after.yaml').setText(after, 'UTF-8')
        true
    }

    private Map decodeMultiline(File manifest, Map entries) {
        // A local exact enum constrains the real Kubernetes YAML-to-JSON decoder.
        File schema = new File(workingDirectory, 'multiline.schema.json')
        schema.setText(groovy.json.JsonOutput.toJson([type: 'object', properties: [data: [type: 'object',
            required: entries.keySet().toList(), properties: entries.collectEntries { key, value ->
                [(key): [type: 'string', enum: [value]]]
            }]]]), 'UTF-8')
        File report = new File(workingDirectory, 'multiline.validation.json')
        def process = new ProcessBuilder('kubeconform', '-output', 'json', '-schema-location', schema.toURI().toString(), manifest.absolutePath)
            .redirectErrorStream(true).redirectOutput(report).start()
        try {
            assert process.waitFor(30, TimeUnit.SECONDS): 'Kubernetes decoder validation timed out'
            [exitCode: process.exitValue(), output: report.getText('UTF-8')]
        } finally {
            if (process.alive) process.destroyForcibly()
        }
    }

    def 'late #phase failure emits no partial Engine YAML or temporary input copies'() {
        given:
        File published = previousPublication(fixture('order'), 'prod')
        def previous = published.bytes
        File checkout = localOrderInputs('3-kafka-user.render.groovy') { script ->
            '''import io.schelm.manifests.kubernetes.configuration.ConfigMap
               import io.schelm.manifests.kubernetes.workload.Deployment
            ''' + script + suffix
        }

        when:
        def stdoutResult = runJar(checkout, 'test', phase.startsWith('pod conflict') ? ['--stacktrace'] : [])
        def result = runJar(checkout, 'test', ['--output', 'rendered'])

        then:
        stdoutResult.exitCode == (phase == 'interrupt' ? 12 : phase in ['uncheckable', 'check'] ? 10 : 9)
        stdoutResult.stdout.empty
        stdoutResult.stderr.contains(message)
        result.exitCode == (phase == 'interrupt' ? 12 : phase in ['uncheckable', 'check'] ? 10 : 9)
        result.stdout.empty
        result.stderr.contains(message)
        !result.stderr.contains('Published ')
        published.bytes == previous
        if (phase.startsWith('pod conflict')) {
            assert stdoutResult.stderr.contains("/spec/template/spec: volume 'config' differs at /configMap/optional between volumes[0] and volumes[1]")
            assert result.stderr =~ /entry=[1-9]\d*; root=1/
            assert published.parentFile.list().toList() == ['application.yaml']
        }
        if (phase in ['prepare', 'script', 'backend'] || phase.startsWith('pod conflict')) {
            assert result.stderr.contains('source role=render inputs')
            assert !result.stderr.contains(new File(checkout, 'inputs').absolutePath)
        }
        noTemporaryInputCopies()

        where:
        phase     | suffix                                                                                                                    | message
        'interrupt' | "\nthrow new java.util.concurrent.CancellationException('SECRET_CANCEL_SENTINEL')\n" | 'Invocation interrupted'
        'prepare' | "\nthis is invalid Groovy !!!!\n"                                                                                        | 'PREPARATION'
        'script'  | "\nthrow new IllegalStateException('late-script-failure')\n"                                                               | 'phase=SCRIPT'
        'backend' | "\nrender(ConfigMap) { data([wrong: 0]); metadata { name 'later' } }\n"                                        | 'phase=BACKEND'
        'pod conflict' | conflictingPod(false)                                                           | 'phase=BACKEND'
        'pod conflict caught by script' | conflictingPod(true)                                            | 'phase=BACKEND'
        'uncheckable' | "\nrender(ConfigMap) { }\n"                                                        | 'MISSING_IDENTITY'
        'postprocess' | "\nrender(ConfigMap) { metadata { name 'later'; annotations(['schelm.io/deployment-id':'other']) } }\n" | 'phase=POSTPROCESS'
        'roundtrip' | "\nrender(ConfigMap) { metadata { name 'later' }; data(['VALUE':'a' + ((char) 0) + 'b']) }\n" | 'phase=POSTPROCESS'
        'check'   | "\nrender(ConfigMap) { metadata { name 'order-service-runtime' } }\n"                    | 'DUPLICATE_RESOURCE'
    }

    private static String conflictingPod(boolean caught) {
        String render = '''
            render(Deployment) {
                metadata { name 'conflicting-pod' }
                spec {
                    matchPodLabels([app: 'conflicting-pod'])
                    template {
                        spec {
                            emptyContainers()
                            volumes {
                                volume { name 'config'; configMap { name 'runtime' } }
                                volume { name 'config'; configMap { name 'runtime'; optional false } }
                            }
                        }
                    }
                }
            }
        '''
        if (caught) {
            return "\ntry { $render } catch (Exception ignored) {}\n"
        }
        return "\n$render\n"
    }

    def 'missing declared #path fails before output without temporary input copies'() {
        given:
        File checkout = localOrderInputs()
        assert new File(checkout, "inputs/$path").delete()

        when:
        def result = runJar(checkout, 'test')

        then:
        result.exitCode == 9
        result.stdout.empty
        result.stderr.contains('RENDERING')
        !result.stderr.contains(new File(checkout, 'inputs').absolutePath)
        noTemporaryInputCopies()

        where:
        path << ['10-order.render.groovy', 'OrderViews.groovy', 'SupplierRender.groovy']
    }

    def 'invalid YAML numeric #problem publishes no output and preserves previous complete files'() {
        given:
        File checkout = resolvedOrderCheckout { it.replaceAll('application: .*', 'application: numbers.yaml') }
        File source = new File(checkout, 'numbers.yaml')
        String valid = new File(fixture('order'), 'models/application.acme-order-application.yaml').getText('UTF-8')
        source.setText(valid, 'UTF-8')
        File published = previousPublication(checkout, 'test')
        byte[] previous = published.bytes
        source.setText(valid.replace('maximumOrderSize: 100', 'maximumOrderSize: ' + literal), 'UTF-8')
        byte[] original = source.bytes

        when:
        def stdout = runJar(checkout, 'test')
        def directory = runJar(checkout, 'test', ['--output', 'rendered'])

        then:
        [stdout, directory].every {
            it.exitCode == 5 && it.stdout.empty && it.stderr.contains('APPLICATION_MODEL')
        }
        published.bytes == previous
        source.bytes == original
        !stdout.stderr.contains(literal)
        !directory.stderr.contains(literal)
        noTemporaryInputCopies()

        where:
        problem           | literal
        'integer budget'  | '9' * 1001
        'decimal scale'   | '1e1001'
        'non finite'      | '.NaN'
        'target overflow' | '123456789012345678901234567890'
    }

    def 'invalid completed application returns diagnostics and no YAML'() {
        given:
        File checkout = resolvedOrderCheckout { it.replaceAll('application: .*', 'application: invalid.yaml') }
        new File(checkout, 'invalid.yaml').text = new File(fixture('order'), 'models/application.acme-order-application.yaml')
            .text.replace('  maximumOrderSize: 100', '')

        when:
        def result = runJar(checkout, 'prod')

        then:
        result.exitCode == 5
        result.stdout.empty
        result.stderr.contains('APPLICATION_MODEL')
        result.stderr.contains('maximumOrderSize')
    }

    def 'render check context follows the descriptor schema and cannot infer namespace'() {
        given:
        File checkout = resolvedOrderCheckout { it.replaceAll('render:\n  defaultNamespace: .*\n', '') }

        when:
        def result = runJar(checkout, 'prod')

        then:
        result.exitCode == 10
        result.stdout.empty
        result.stderr.contains('MISSING_NAMESPACE')
    }

    private static String withOrderConfigEntries(String script, Map entries) {
        String call = 'SupplierRender.renderConfig(this, OrderViews.from(metadata, order))'
        assert script.contains(call)
        script.replace(call, """def view = OrderViews.from(metadata, order)
view.configEntries = view.configEntries + ${entries.inspect()}
SupplierRender.renderConfig(this, view)""")
    }

    private File localOrderInputs(String entry, Closure<String> edit) {
        File checkout = localOrderInputs()
        File script = new File(checkout, 'inputs/' + entry)
        assert script.isFile()
        script.setText(edit(script.getText('UTF-8')), 'UTF-8')
        checkout
    }

    private File localOrderInputs() {
        File checkout = resolvedOrderCheckout { it + '  inputs: inputs\n' }
        File inputs = new File(checkout, 'inputs')
        inputs.mkdirs()
        new ZipFile(new File(fixture('order'), 'packages/order-package-0.1.0-SNAPSHOT.zip')).withCloseable { archive ->
            def descriptor = archive.getInputStream(archive.getEntry('package.yaml')).withCloseable { io.schelm.distribution.ProductDescriptor.read(it.bytes, 'local input fixture') }
            (descriptor.scriptEntries() + descriptor.scriptHelpers()).each { path ->
                new File(inputs, path).bytes = archive.getInputStream(archive.getEntry('render/' + path)).withCloseable { it.bytes }
            }
        }
        checkout
    }

    private static byte[] innerResource(File product, String role, String resource) {
        byte[] found = new ZipFile(product).withCloseable { archive ->
            def descriptor = archive.getInputStream(archive.getEntry('package.yaml')).withCloseable {
                io.schelm.distribution.ProductDescriptor.read(it.bytes, 'executable fixture')
            }
            new JarInputStream(archive.getInputStream(archive.getEntry(descriptor.roleJar(role)))).withCloseable { jar ->
                for (def entry; (entry = jar.nextJarEntry) != null;) {
                    if (entry.name == resource) return jar.bytes
                }
            }
        }
        if (found == null) throw new AssertionError('Missing ' + resource + ' in ' + product)
        found
    }

    private static boolean writeRendered(String environment, String yaml) {
        def directory = new File(System.getProperty('schelm.cli.rendered'))
        directory.mkdirs()
        new File(directory, "${environment}.yaml").text = yaml
        true
    }

    private static List documents(String yaml) {
        yaml.split('(?m)^---$').findAll { !it.isBlank() }.collect { new YamlSlurper().parseText(it) }
    }

    private boolean noTemporaryInputCopies() {
        File directory = new File(workingDirectory, 'process-tmp')
        !directory.listFiles().any { it.name.startsWith('schelm-render-input-') }
    }

    private static File fixture(String name) {
        new File(System.getProperty('schelm.cli.fixtures'), name)
    }

    private File orderCheckout(Closure<String> editDescriptor) {
        File original = fixture('order')
        File checkout = new File(workingDirectory, 'checkout')
        checkout.mkdir()
        ['packages', 'models'].each { name ->
            ResolvedFixture.copyTree(new File(original, name).toPath(), new File(checkout, name).toPath())
        }
        ResolvedFixture.copyConfig(original.toPath(), checkout.toPath())
        String descriptor = new File(original, 'schelm.yaml').text
        new File(checkout, 'schelm.yaml').text = editDescriptor(descriptor)
        checkout
    }

    private File resolvedOrderCheckout(Closure<String> editDescriptor) {
        File checkout = orderCheckout(editDescriptor)
        ResolvedFixture.copyState(fixture('order').toPath(), checkout.toPath())
        checkout
    }

    private File previousPublication(File checkout, String environment) {
        File published = new File(workingDirectory, 'rendered/application.yaml')
        previousPublications[environment].prepare(published.toPath()) {
            def result = runJar(checkout, environment, ['--output', 'rendered'])
            assert result.exitCode == 0 : result.stderr
            assert result.stdout.empty
            assert published.bytes == getClass().getResource('/order/' + environment + '.yaml').bytes
        }
        published
    }

    private Map runJar(File checkout, String environment, List<String> outputOptions = []) {
        invoke(checkout, ['render', checkout.absolutePath, '--environment', environment] + outputOptions)
    }

    private Map resolve(File checkout) {
        invoke(checkout, ['resolve', checkout.absolutePath, '-e', 'test'])
    }

    private Map invoke(File checkout, List<String> arguments) {
        File output = new File(workingDirectory, 'stdout')
        File errors = new File(workingDirectory, 'stderr')
        File temporary = new File(workingDirectory, 'process-tmp')
        temporary.mkdirs()
        Process process = new ProcessBuilder(JourneyJava.command() + ['-Djava.io.tmpdir=' + temporary.absolutePath, '-jar',
            System.getProperty('schelm.cli.jar')] + arguments)
            .directory(workingDirectory).redirectOutput(output).redirectError(errors).start()
        try {
            assert process.waitFor(45, TimeUnit.SECONDS): 'schelm-cli.jar did not exit'
            [exitCode: process.exitValue(), stdout: output.getText('UTF-8'), stderr: errors.getText('UTF-8')]
        } finally {
            if (process.alive) process.destroyForcibly()
        }
    }
}
