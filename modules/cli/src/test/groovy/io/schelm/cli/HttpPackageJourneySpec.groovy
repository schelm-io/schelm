// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli

import com.sun.net.httpserver.HttpServer
import com.sun.net.httpserver.HttpExchange
import groovy.yaml.YamlSlurper
import spock.lang.Shared
import spock.lang.Specification
import spock.lang.TempDir

import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.concurrent.CountDownLatch
import java.util.jar.*
import java.util.zip.*

/** Actual separate CLI processes consume separately built producers over HTTP, never a producer classpath. */
class HttpPackageJourneySpec extends Specification {
    @Shared @TempDir File baselineDirectory
    @Shared File verifiedCheckout
    @TempDir File directory
    File repository
    File checkout
    HttpServer server
    volatile String applicationResponse = 'fixed'
    CountDownLatch finishOversizedResponse = new CountDownLatch(1)
    CountDownLatch prematureBodyClosed = new CountDownLatch(1)
    volatile long advertisedBodyBytes, sentBodyBytes
    private static final long ARCHIVE_LIMIT = 64L * 1024 * 1024
    List<String> requests = Collections.synchronizedList([])

    def setupSpec() {
        File fixture = new File(System.getProperty('schelm.cli.fixtures'), 'order')
        verifiedCheckout = new File(baselineDirectory, 'verified-checkout')
        verifiedCheckout.mkdirs()
        // Copy only authored inputs and finished products: never inherit an earlier lock/cache.
        ResolvedFixture.copyConfig(fixture.toPath(), verifiedCheckout.toPath())
        copyTree(new File(fixture, 'models'), new File(verifiedCheckout, 'models'))
        copyTree(new File(fixture, 'packages'), new File(verifiedCheckout, 'packages'))
        // Observable Package Script execution, with unchanged rendered payload and member JARs.
        File app = new File(verifiedCheckout, 'packages/order-package-0.1.0-SNAPSHOT.zip')
        String script
        String entry = 'render/10-order.render.groovy'
        new ZipFile(app).withCloseable { zip -> script = zip.getInputStream(zip.getEntry(entry)).withCloseable { it.getText('UTF-8') } }
        script = "println 'PACKAGE_SCRIPT_EXECUTED'\n" + script
        String scriptHash = HexFormat.of().formatHex(MessageDigest.getInstance('SHA-256').digest(script.getBytes('UTF-8')))
        rewriteProduct(app, [:], [(entry): { ignored -> script }, 'metadata/sbom.cdx.json': { text ->
            def bom = new groovy.json.JsonSlurper().parseText(text)
            bom.components.find { it['bom-ref'] == entry }.hashes = [[alg: 'SHA-256', content: scriptHash]]
            groovy.json.JsonOutput.toJson(bom)
        }])
        assert !new File(verifiedCheckout, 'locks').exists()
        assert !new File(verifiedCheckout, '.schelm').exists()
        ['test', 'prod'].each { stage ->
            assert invokeIn(baselineDirectory, verifiedCheckout, 'resolve', ['--operations', 'default', '--write-lock'], stage).exit == 0
            assert invokeIn(baselineDirectory, verifiedCheckout, 'resolve', ['--write-lock'], stage).exit == 0
        }
    }

    def setup() {
        repository = new File(directory, 'repository')
        File source = new File(new File(System.getProperty('schelm.cli.fixtures')).parentFile, 'fixture-repository')
        copyTree(source, repository)
        remoteProduct('order-package').bytes = new File(verifiedCheckout, 'packages/order-package-0.1.0-SNAPSHOT.zip').bytes
        server = HttpServer.create(new InetSocketAddress('127.0.0.1', 0), 0)
        server.createContext('/') { exchange ->
            String path = exchange.requestURI.path.substring(1)
            requests.add(path)
            File artifact = new File(repository, path)
            if (artifact.isFile() && artifact.canonicalPath.startsWith(repository.canonicalPath + File.separator)) {
                String mode = artifact.name.startsWith('order-package-') ? applicationResponse : 'fixed'
                serveProduct(exchange, artifact, mode)
            } else {
                exchange.sendResponseHeaders(404, -1)
                exchange.close()
            }
        }
        server.start()
        checkout = new File(directory, 'gitops')
        checkout.mkdirs()
        File fixture = new File(System.getProperty('schelm.cli.fixtures'), 'order')
        copyTree(new File(fixture, 'models'), new File(checkout, 'models'))
        ResolvedFixture.copyConfig(fixture.toPath(), checkout.toPath())
        File descriptor = new File(checkout, 'schelm.yaml')
        descriptor.text = descriptor.text.replace('location: packages/order-package-0.1.0-SNAPSHOT.zip',
                'location: maven:io.schelm:order-package:0.1.0-SNAPSHOT') + 'repository: ' + 'http://127.0.0.1:' + server.address.port + '/' + '\n'
        File project = new File(checkout, 'ops.schelm.yaml')
        project.text = project.text.replace('location: packages/ops-package-0.1.0-SNAPSHOT.zip',
                'location: maven:io.schelm:ops-package:0.1.0-SNAPSHOT') + 'repository: ' + 'http://127.0.0.1:' + server.address.port + '/' + '\n'
    }
    private void serveProduct(HttpExchange exchange, File artifact, String mode) {
        try {
            if (mode.startsWith('status ')) {
                exchange.sendResponseHeaders(Integer.parseInt(mode.substring(7)), -1)
            } else if (mode == 'oversized length') {
                exchange.sendResponseHeaders(200, ARCHIVE_LIMIT + 1)
            } else if (mode == 'oversized chunked') {
                exchange.sendResponseHeaders(200, 0)
                byte[] buffer = new byte[65536]
                exchange.responseBody.withCloseable { output ->
                    for (long sent = 0; sent <= ARCHIVE_LIMIT; sent += buffer.length) output.write(buffer)
                    // Require rejection while receiving, rather than a size check after the body ends.
                    finishOversizedResponse.await()
                }
            } else if (mode == 'truncated') {
                advertisedBodyBytes = artifact.length() + 1
                exchange.sendResponseHeaders(200, advertisedBodyBytes)
                Files.newInputStream(artifact.toPath()).withCloseable { input ->
                    // Let exchange.close perform the first body close so its short-body failure closes the socket.
                    byte[] prefix = input.readNBytes(128)
                    exchange.responseBody.write(prefix)
                    exchange.responseBody.flush()
                    sentBodyBytes = prefix.length
                }
            } else {
                exchange.sendResponseHeaders(200, mode == 'chunked' ? 0 : artifact.length())
                exchange.responseBody.withCloseable { output -> Files.copy(artifact.toPath(), output) }
            }
        } catch (IOException failure) {
            // Cancellation/truncation deliberately closes these response bodies before completion.
            if (!(mode in ['oversized length', 'oversized chunked', 'truncated'])) throw failure
        } finally {
            exchange.close()
            if (mode == 'truncated') prematureBodyClosed.countDown()
        }
    }
    def cleanup() { finishOversizedResponse.countDown(); server?.stop(0) }

    def 'fresh #command requires prior admission before retrieval or Model evaluation'() {
        given:
        File model = new File(checkout, 'models/test.environment.groovy')
        model.text = "println 'MODEL_EXECUTED'\n" + model.text
        File output = new File(directory, 'output')
        output.mkdirs()
        new File(output, 'old.txt').text = 'previous complete output'

        when:
        def result = invoke(command, command == 'render' ? ['--environment', 'test', '--output', output.absolutePath] : [])

        then:
        result.exit == 6
        result.stdout.empty
        result.stderr.contains('Missing local Package selection')
        !result.stderr.contains('MODEL_EXECUTED')
        !result.stderr.contains('PACKAGE_SCRIPT_EXECUTED')
        requests.empty
        output.list().toList() == ['old.txt']
        new File(output, 'old.txt').text == 'previous complete output'
        !new File(checkout, '.schelm').exists()

        where:
        command << ['render', 'schemas']
    }

    def '#command with #missing and #locator sources is cache-only before evaluated code or publication'() {
        given:
        ResolvedFixture.copyPins(verifiedCheckout.toPath(), checkout.toPath())
        copyTree(new File(verifiedCheckout, '.schelm'), new File(checkout, '.schelm'))
        if (locator == 'local') {
            File descriptor = new File(checkout, 'schelm.yaml')
            descriptor.text = descriptor.text
                .replace('maven:io.schelm:order-package:0.1.0-SNAPSHOT', remoteProduct('order-package').toURI().toString())
            File project = new File(checkout, 'ops.schelm.yaml')
        project.text = project.text.replace('maven:io.schelm:ops-package:0.1.0-SNAPSHOT', remoteProduct('ops-package').toURI().toString())
        }
        if (missing in ['application', 'operator']) assert cacheProduct(missing).delete()
        else {
            Properties lock = readPin('operator')
            lock.remove('operator.sha256')
            writePin('operator', lock)
        }
        // Keep all prepared trees and original sources: neither substitutes for the required archive/pin.
        File marker = new File(directory, 'model-executed')
        File model = new File(checkout, 'models/test.environment.groovy')
        model.text = "new File('${marker.absolutePath}').text = 'executed'\nthrow new AssertionError('MODEL_EXECUTED')\n"
        Map reviewed = treeDigests(new File(checkout, 'locks'))
        Map evidence = treeDigests(new File(checkout, '.schelm'))
        File output = new File(directory, 'output')
        output.mkdirs()
        new File(output, 'application.yaml').bytes = getClass().getResource('/order/prod.yaml').bytes
        byte[] previous = new File(output, 'application.yaml').bytes
        File schemas = new File(checkout, 'schemas')
        schemas.mkdir()
        new File(schemas, 'old').text = 'previous complete schemas'

        when:
        def result = invoke(command, command == 'render' ? ['-e', 'test', '-o', output.absolutePath] : [])

        then:
        result.exit == 6
        result.stdout.empty
        (missing == 'pin' ? result.stderr.contains('Invalid fields in Operator lock') : result.stderr.contains('Missing locally resolved Package archive'))
        requests.empty
        !marker.exists()
        !result.stderr.contains('MODEL_EXECUTED')
        !result.stderr.contains('PACKAGE_SCRIPT_EXECUTED')
        treeDigests(new File(checkout, 'locks')) == reviewed
        treeDigests(new File(checkout, '.schelm')) == evidence
        output.list().toList() == ['application.yaml']
        new File(output, 'application.yaml').bytes == previous
        schemas.list().toList() == ['old']
        new File(schemas, 'old').text == 'previous complete schemas'
        !directory.list().any { it.contains('staging') || it.contains('backup') }
        !checkout.list().any { it.contains('staging') || it.contains('backup') }

        where:
        [command, missing, locator] << [['render', 'schemas'], ['application', 'operator', 'pin'], ['HTTP', 'local']].combinations()
    }

    def 'warm schemas uses verified archives with zero requests and works after source shutdown'() {
        given:
        ResolvedFixture.copyPins(verifiedCheckout.toPath(), checkout.toPath())
        copyTree(new File(verifiedCheckout, '.schelm'), new File(checkout, '.schelm'))
        File model = new File(checkout, 'models/test.environment.groovy')
        model.text = "throw new AssertionError('MODEL_EXECUTED')\n"
        Map reviewed = treeDigests(new File(checkout, 'locks'))

        when:
        def online = invoke('schemas')
        Map schemas = treeDigests(new File(checkout, 'schemas'))
        server.stop(0)
        def offline = invoke('schemas')

        then:
        online.exit == 0
        offline.exit == 0
        online.stdout.empty
        offline.stdout.empty
        requests.empty
        treeDigests(new File(checkout, 'schemas')) == schemas
        treeDigests(new File(checkout, 'locks')) == reviewed
        !online.stderr.contains('MODEL_EXECUTED')
        !offline.stderr.contains('MODEL_EXECUTED')
        !online.stderr.contains('PACKAGE_SCRIPT_EXECUTED')
        !offline.stderr.contains('PACKAGE_SCRIPT_EXECUTED')
    }

    private static Map treeDigests(File root) {
        Map result = [:]
        root.eachFileRecurse { file ->
            if (file.file) result[root.toPath().relativize(file.toPath()).toString()] =
                HexFormat.of().formatHex(MessageDigest.getInstance('SHA-256').digest(file.bytes))
        }
        result
    }

    def 'fresh GitOps checkout resolves the two finished HTTP products and reproduces completed Order test and prod output'() {
        expect:
        checkout.list().toSet() == ['schelm.yaml', 'schelm-repo.yaml', 'ops.schelm.yaml', 'models'].toSet()
        !new File(checkout, 'build.gradle').exists()
        !new File(checkout, 'packages').exists()

        when:
        def resolved = invoke('resolve')
        assert resolved.exit == 0 : resolved.stderr

        then:
        assert resolved.exit == 0 : resolved.stderr
        resolved.stdout.empty
        requests.size() == 2
        requests*.tokenize('/')*.last().toSet() == [
            'order-package-0.1.0-SNAPSHOT.zip', 'ops-package-0.1.0-SNAPSHOT.zip'].toSet()
        !new File(checkout, 'locks').exists()

        when:
        def warmResolve = invoke('resolve')
        def opsPin = invoke('resolve', ['--operations', 'default', '--write-lock'])
        def appPin = invoke('resolve', ['--write-lock'])
        def prodPinDir = new File(verifiedCheckout, 'locks/prod')
        copyTree(prodPinDir, new File(checkout, 'locks/prod'))
        Map lock = treeDigests(new File(checkout, 'locks'))

        then:
        [warmResolve, opsPin, appPin]*.exit == [0, 0, 0]
        warmResolve.stderr.contains('local selection')
        requests.size() == 2
        pins().stringPropertyNames().findAll { it.endsWith('.sha256') }.toSet() == ['application.sha256', 'operator.sha256'].toSet()
        new File(checkout, '.schelm/packages').listFiles().every { it.name ==~ /[a-f0-9]{64}/ }

        when:
        // Recreate all materialized files from the committed lock via HTTP, then work without HTTP.
        new File(checkout, '.schelm').deleteDir()
        requests.clear()
        def replay = invoke('resolve')

        then:
        assert replay.exit == 0 : replay.stderr
        requests.size() == 2
        treeDigests(new File(checkout, 'locks')) == lock

        when:
        requests.clear()
        def warm = invoke('render', ['-e', 'test'])
        assert warm.exit == 0 : warm.stderr
        assert warm.stderr.contains('PACKAGE_SCRIPT_EXECUTED')
        assert documents(warm.stdout) == documents(getClass().getResource('/order/test.yaml').text)
        assert requests.empty
        server.stop(0)
        // Verified archives alone suffice; preparation may be recreated locally.
        assert new File(checkout, '.schelm/prepared').deleteDir()
        def test = invoke('render', ['--environment', 'test'])
        def prod = invoke('render', ['--environment', 'prod', '--output', new File(directory, 'output').absolutePath])

        then:
        assert test.exit == 0 : test.stderr
        assert prod.exit == 0 : prod.stderr
        test.stdout == warm.stdout
        documents(test.stdout) == documents(getClass().getResource('/order/test.yaml').text)
        prod.stdout.empty
        requests.empty
        documents(new File(directory, 'output/application.yaml').text) == documents(getClass().getResource('/order/prod.yaml').text)
        // Schema bytes remain in their original thin member JAR; text has one outer execution source.
        new ZipFile(cacheProduct('application')).withCloseable { archive ->
            assert archive.getEntry('render/10-order.render.groovy') != null
            def descriptor = productDescriptor(archive)
            new JarInputStream(archive.getInputStream(archive.getEntry(descriptor.roleJar('applicationJar')))).withCloseable { jar ->
                assert jarEntries(jar).any { it.startsWith('META-INF/schelm/json-schema/') && it.endsWith('.schema.json') }
            }
            new JarInputStream(archive.getInputStream(archive.getEntry(descriptor.roleJar('applicationJar')))).withCloseable { jar ->
                assert !jarEntries(jar).any { it.startsWith('META-INF/schelm/render/') }
            }
            true
        }
    }

    def '#problem fails before Model evaluation and preserves the complete previous output'() {
        given:
        // Setup is shared; each failure still runs its own real CLI against independent HTTP inputs.
        ResolvedFixture.copyPins(verifiedCheckout.toPath(), checkout.toPath())
        copyTree(new File(verifiedCheckout, '.schelm'), new File(checkout, '.schelm'))
        File output = new File(directory, 'output')
        output.mkdirs()
        new File(output, 'application.yaml').bytes = getClass().getResource('/order/prod.yaml').bytes
        byte[] previous = new File(output, 'application.yaml').bytes
        File model = new File(checkout, 'models/test.environment.groovy')
        model.text = "println 'MODEL_EXECUTED'\n" + model.text
        mutate(problem)

        when:
        boolean retrieval = problem in ['repository unavailable', 'missing artifact', 'changed remote bytes']
        def result = retrieval ? invoke('resolve') : invoke('render', ['--environment', 'test', '--output', output.absolutePath])

        then:
        result.exit == (problem == 'repository unavailable' ? 8 : problem == 'missing artifact' ? 7 : 6)
        result.stdout.empty
        result.stderr.contains(retrieval ? '[RESOLUTION]' : '[LOCK]')
        retrieval || requests.empty
        if (problem == 'corrupt local bytes') {
            File corrupted = cacheProduct('application')
            assert result.stderr.contains('cached archive ' + corrupted.canonicalPath)
            assert result.stderr.contains('expected SHA-256 ' + pins().getProperty('application.sha256'))
            assert result.stderr.contains('actual SHA-256 ' + HexFormat.of().formatHex(MessageDigest.getInstance('SHA-256').digest(corrupted.bytes)))
        } else assert !result.stderr.contains(checkout.absolutePath)
        !result.stderr.contains('MODEL_EXECUTED')
        !result.stderr.contains('PACKAGE_SCRIPT_EXECUTED')
        output.list().toList() == ['application.yaml']
        new File(output, 'application.yaml').bytes == previous
        !directory.list().any { it.contains('staging') || it.contains('backup') }

        where:
        problem                  | message
        'repository unavailable' | 'Package resolution failed'
        'missing artifact'       | 'HTTP 404'
        'changed remote bytes'   | 'Checksum mismatch'
        'corrupt local bytes'    | 'Checksum mismatch'
        'malformed YAML'         | 'Invalid product descriptor'
        'duplicate YAML'         | 'duplicate key id'
        'unknown YAML'           | 'external name'
        'YAML merge'             | 'unsupported tag'
        'YAML alias'             | 'anchors/aliases'
        'YAML type selector'     | 'external name'
        'YAML CSV list'          | 'jars'
        'missing renderer'       | 'Application requires'
        'identity'               | 'order-service:0.1.0-SNAPSHOT'
        'runtime'                | 'runtime'
        'provided contract'      | 'requires contract missing'
        'missing pin'            | 'must pin exactly'
        'extra pin'              | 'must pin exactly'
        'inconsistent selection' | 'application.version'
        'class collision'        | 'Colliding class'
        'runtime collision'      | 'provided runtime'
        'implicit classpath'     | 'Class-Path'
        'wrong application member' | 'applicationType'
        'missing packaged text'  | 'declared product membership'
        'modified extracted jar' | 'prepared product'
        'modified extracted text'| 'prepared product'
    }

    def 'explicit resolve cold HTTP digest conflict shows safe origin and pins without a secret-bearing retrieval path'() {
        given:
        ResolvedFixture.copyPins(verifiedCheckout.toPath(), checkout.toPath())
        Map lock = treeDigests(new File(checkout, 'locks'))
        Map reviewed = lock
        String expected = pins().getProperty('application.sha256')
        File replacement = new File(repository, 'SECRET_RETRIEVAL_TOKEN.zip')
        replacement.text = 'replacement bytes must fail before ZIP interpretation'
        String actual = HexFormat.of().formatHex(MessageDigest.getInstance('SHA-256').digest(replacement.bytes))
        File descriptor = new File(checkout, 'schelm.yaml')
        descriptor.text = descriptor.text.replace('maven:io.schelm:order-package:0.1.0-SNAPSHOT',
            "http://127.0.0.1:${server.address.port}/SECRET_RETRIEVAL_TOKEN.zip")

        when:
        def rejected = invoke('resolve')

        then:
        rejected.exit == 6
        rejected.stdout.empty
        rejected.stderr.contains("application Package 'order-service:0.1.0-SNAPSHOT'")
        rejected.stderr.contains("http://127.0.0.1:${server.address.port}/[path omitted]")
        rejected.stderr.contains('expected SHA-256 ' + expected)
        rejected.stderr.contains('actual SHA-256 ' + actual)
        rejected.stderr.contains('[RESOLUTION]')
        !rejected.stderr.contains('SECRET_RETRIEVAL_TOKEN')
        !rejected.stderr.contains('at com.blackbuild.')
        !rejected.stderr.contains('at io.schelm.')
        treeDigests(new File(checkout, 'locks')) == reviewed
        noDownloadLeftovers()
    }

    def 'explicit resolve accepts actual pinned ZIP bytes over chunked HTTP without Content-Length'() {
        given:
        ResolvedFixture.copyPins(verifiedCheckout.toPath(), checkout.toPath())
        copyTree(new File(verifiedCheckout, '.schelm'), new File(checkout, '.schelm'))
        Map lock = treeDigests(new File(checkout, 'locks'))
        String applicationHash = pins().getProperty('application.sha256')
        removeApplicationCache(applicationHash)
        applicationResponse = 'chunked'

        when:
        def result = invoke('resolve')

        then:
        assert result.exit == 0 : result.stderr
        result.stdout.empty
        cacheProduct('application').bytes == remoteProduct('order-package').bytes
        treeDigests(new File(checkout, 'locks')) == lock
        new File(checkout, '.schelm/prepared/' + applicationHash).directory
        requests.any { it.endsWith('/order-package-0.1.0-SNAPSHOT.zip') }
        noDownloadLeftovers()
    }

    def '#response HTTP retrieval fails before Model evaluation without publishing or retaining partial products'() {
        given:
        ResolvedFixture.copyPins(verifiedCheckout.toPath(), checkout.toPath())
        copyTree(new File(verifiedCheckout, '.schelm'), new File(checkout, '.schelm'))
        Map lock = treeDigests(new File(checkout, 'locks'))
        String applicationHash = pins().getProperty('application.sha256')
        String operatorHash = pins().getProperty('operator.sha256')
        removeApplicationCache(applicationHash)
        File output = new File(directory, 'output')
        output.mkdirs()
        new File(output, 'application.yaml').bytes = getClass().getResource('/order/prod.yaml').bytes
        byte[] previous = new File(output, 'application.yaml').bytes
        File model = new File(checkout, 'models/test.environment.groovy')
        model.text = "println 'MODEL_EXECUTED'\n" + model.text
        applicationResponse = response

        when:
        def result = invoke('resolve')

        then:
        result.exit == (response == 'truncated' ? 8 : 6)
        if (response == 'truncated') {
            assert prematureBodyClosed.await(2, TimeUnit.SECONDS)
            assert sentBodyBytes > 0 && sentBodyBytes < advertisedBodyBytes
            assert result.stderr.contains('body transport failed before the complete archive arrived')
        }
        result.stdout.empty
        result.stderr.contains('[RESOLUTION]')
        !result.stderr.contains(checkout.absolutePath)
        !result.stderr.contains('Checksum mismatch')
        !result.stderr.contains('MODEL_EXECUTED')
        !result.stderr.contains('PACKAGE_SCRIPT_EXECUTED')
        treeDigests(new File(checkout, 'locks')) == lock
        output.list().toList() == ['application.yaml']
        new File(output, 'application.yaml').bytes == previous
        !new File(checkout, '.schelm/prepared/' + applicationHash).exists()
        !new File(checkout, '.schelm/packages/' + applicationHash).exists()
        new File(checkout, '.schelm/prepared').list().toSet() == [operatorHash].toSet()
        new File(checkout, '.schelm/packages').list().toSet() == [operatorHash].toSet()
        requests.any { it.endsWith('/order-package-0.1.0-SNAPSHOT.zip') }
        noDownloadLeftovers()
        !directory.list().any { it.contains('staging') || it.contains('backup') }

        where:
        response            | message
        'oversized chunked' | 'Oversized Package archive'
        'oversized length'  | 'Oversized Package archive'
        'truncated'         | 'Package resolution failed'
    }

    def 'retained HTTP #status maps to OS #expected and preserves reviewed lock and old output'() {
        given:
        ResolvedFixture.copyPins(verifiedCheckout.toPath(), checkout.toPath())
        Map reviewed = treeDigests(new File(checkout, 'locks'))
        File output = new File(directory, 'output')
        output.mkdir()
        new File(output, 'old').text = 'complete old output'
        applicationResponse = 'status ' + status

        when:
        def result = invoke('resolve')

        then:
        result.exit == expected
        result.stdout.empty
        result.stderr.contains('Package retrieval HTTP status=' + status)
        !result.stderr.contains('http://127.0.0.1')
        treeDigests(new File(checkout, 'locks')) == reviewed
        new File(output, 'old').text == 'complete old output'
        !new File(directory, '.output.schelm-backup').exists()
        !new File(directory, '.output.schelm-staging').exists()
        noDownloadLeftovers()

        where:
        status | expected
        401    | 7
        403    | 7
        404    | 7
        302    | 7
        408    | 8
        429    | 8
        503    | 8
        600    | 7
    }

    def 'a controlled TLS handshake failure returns REMOTE with no payload or new publication'() {
        given:
        def tls = com.sun.net.httpserver.HttpsServer.create(new InetSocketAddress('127.0.0.1', 0), 0)
        def context = javax.net.ssl.SSLContext.getInstance('TLS')
        context.init(null, null, null) // Deliberately no server key: negotiation fails, never an HTTP response.
        tls.httpsConfigurator = new com.sun.net.httpserver.HttpsConfigurator(context)
        tls.createContext('/') { exchange -> exchange.close() }
        tls.start()
        File descriptor = new File(checkout, 'schelm.yaml')
        descriptor.text = descriptor.text.replace('http://127.0.0.1:' + server.address.port,
                'https://127.0.0.1:' + tls.address.port)
        File output = new File(directory, 'output')
        output.mkdir()
        new File(output, 'old').text = 'complete old output'

        when:
        def result = invoke('resolve')

        then:
        result.exit == 7
        result.stdout.empty
        !result.stderr.contains('https://127.0.0.1')
        !new File(checkout, 'locks').exists()
        new File(output, 'old').text == 'complete old output'
        noDownloadLeftovers()

        cleanup:
        tls?.stop(0)
    }

    private void removeApplicationCache(String hash) {
        assert new File(checkout, '.schelm/packages/' + hash).deleteDir()
        assert new File(checkout, '.schelm/prepared/' + hash).deleteDir()
    }
    private boolean noDownloadLeftovers() {
        def leftovers = []
        new File(checkout, '.schelm').eachFileRecurse { file ->
            if (file.name.startsWith('.download-')) leftovers.add(file)
        }
        leftovers.empty
    }

    def 'pinned product bytes keep their identity across HTTP Maven direct URL and local file locations'() {
        given:
        ResolvedFixture.copyPins(verifiedCheckout.toPath(), checkout.toPath())

        when:
        def resolution = invoke('resolve')
        assert resolution.exit == 0 : resolution.stderr
        Map lock = treeDigests(new File(checkout, 'locks'))
        new File(checkout, '.schelm').deleteDir()
        File descriptor = new File(checkout, 'schelm.yaml')
        descriptor.text = descriptor.text.replace('maven:io.schelm:order-package:0.1.0-SNAPSHOT',
            'http://127.0.0.1:' + server.address.port + '/io/schelm/order-package/0.1.0-SNAPSHOT/order-package-0.1.0-SNAPSHOT.zip')
        File project = new File(checkout, 'ops.schelm.yaml')
        project.text = project.text.replace('maven:io.schelm:ops-package:0.1.0-SNAPSHOT', remoteProduct('ops-package').toURI().toString())
        def direct = invoke('resolve')
        new File(checkout, '.schelm').deleteDir()
        descriptor.text = descriptor.text.replace('http://127.0.0.1:' + server.address.port + '/io/schelm/order-package/0.1.0-SNAPSHOT/order-package-0.1.0-SNAPSHOT.zip',
            remoteProduct('order-package').toURI().toString())
        server.stop(0)
        def local = invoke('resolve')
        def rendered = invoke('render', ['--environment', 'test'])

        then:
        assert resolution.exit == 0 : resolution.stderr
        assert direct.exit == 0 : direct.stderr
        assert local.exit == 0 : local.stderr
        assert rendered.exit == 0 : rendered.stderr
        treeDigests(new File(checkout, 'locks')) == lock
        documents(rendered.stdout) == documents(getClass().getResource('/order/test.yaml').text)
    }

    def 'changed authoritative outer Script and helper bytes affect execution without inner-JAR copies'() {
        given:
        ResolvedFixture.copyPins(verifiedCheckout.toPath(), checkout.toPath())
        def resolution = invoke('resolve')
        assert resolution.exit == 0 : resolution.stderr
        File root = remoteProduct('order-package')
        rewriteProduct(root, [:], [
            'render/10-order.render.groovy': { text ->
                def call = 'SupplierRender.renderConfig(this, OrderViews.from(metadata, order))'
                assert text.contains(call)
                text.replace(call, """def view = OrderViews.from(metadata, order)
view.configEntries = view.configEntries + ['OUTER_SCRIPT':'selected']
SupplierRender.renderConfig(this, view)""")
            },
            'render/OrderViews.groovy': { text ->
                def entries = 'configEntries: OrderConfigEntriesProjection.from(application)'
                assert text.contains(entries)
                text.replace(entries, "configEntries: (OrderConfigEntriesProjection.from(application) + ['OUTER_HELPER':'selected'])")
            }
        ])
        repin(root, 'application')
        new File(checkout, '.schelm').deleteDir()
        def prepared = invoke('resolve')
        assert prepared.exit == 0 : prepared.stderr
        requests.clear()

        when:
        def result = invoke('render', ['--environment', 'test'])

        then:
        assert result.exit == 0 : result.stderr
        documents(result.stdout)[0].data.OUTER_SCRIPT == 'selected'
        documents(result.stdout)[0].data.OUTER_HELPER == 'selected'
        requests.empty
    }

    private void mutate(String problem) {
        if (problem == 'corrupt local bytes') {
            cacheProduct('application').append('corrupt')
            return
        }
        if (problem.startsWith('modified extracted')) {
            File prepared = new File(checkout, '.schelm/prepared/' + pins().getProperty('application.sha256'))
            File member
            prepared.eachFileRecurse { file ->
                if (file.file && (problem.endsWith('jar') ? file.name.startsWith('order-schema-') : file.name == '10-order.render.groovy')) member = file
            }
            assert member != null
            member.append('tampered')
            return
        }
        if (problem in ['missing pin', 'extra pin', 'inconsistent selection']) {
            String role = problem == 'missing pin' ? 'operator' : 'application'
            Properties lock = readPin(role)
            if (problem == 'missing pin') lock.remove('operator.sha256')
            if (problem == 'extra pin') lock.setProperty('supplier.sha256', 'a' * 64)
            if (problem == 'inconsistent selection') lock.setProperty('application.version', '99')
            writePin(role, lock)
            return
        }
        File root = remoteProduct('order-package')
        if (problem == 'repository unavailable') { new File(checkout, '.schelm').deleteDir(); server.stop(0); return }
        if (problem == 'missing artifact') { new File(checkout, '.schelm').deleteDir(); assert remoteProduct('ops-package').delete(); return }
        if (problem == 'changed remote bytes') { new File(checkout, '.schelm').deleteDir(); root.append('changed'); return }
        if (problem == 'class collision') {
            File operator = remoteProduct('ops-package')
            rewriteMember(operator, 'environmentJar', [:], ['io/schelm/order/OrderApplication.class': [0] as byte[]])
            repin(operator, 'operator')
            cachePinned(operator, 'operator')
            return
        }
        if (problem.startsWith('YAML ') || problem.endsWith(' YAML') || problem == 'missing renderer') {
            rewriteProduct(root, [:], ['package.yaml': { text ->
                switch (problem) {
                    case 'malformed YAML': return 'roots: [unterminated'
                    case 'duplicate YAML': return text + "\nid: duplicate\n"
                    case 'YAML merge': return text + "\n<<: {id: hidden}\n"
                    case 'YAML alias': return text + "\nunused: &anchor value\nalias: *anchor\n"
                    default:
                        def data = new YamlSlurper().parseText(text)
                        if (problem == 'unknown YAML') data.unknown = 'rejected'
                        else if (problem == 'YAML type selector') data.roots.application['$type'] = 'java.lang.Runtime'
                        else if (problem == 'YAML CSV list') data.jars = data.jars.join(',')
                        else if (problem == 'missing renderer') data.remove('renderer')
                        else throw new AssertionError('Unknown YAML problem ' + problem)
                        return groovy.json.JsonOutput.toJson(data)
                }
            }])
        } else if (problem == 'runtime collision') {
            rewriteMember(root, 'applicationJar', [:], ['io/schelm/api/Application.class': [0] as byte[]])
        } else if (problem == 'implicit classpath') {
            rewriteMember(root, 'applicationJar', ['Manifest-Version: 1.0': 'Manifest-Version: 1.0\r\nClass-Path: hidden.jar'], [:])
        } else if (problem == 'wrong application member') {
            rewriteProduct(root, [:], ['package.yaml': { text ->
                def data = new groovy.yaml.YamlSlurper().parseText(text)
                data.roots.application.jar = data.targets[0].jar
                groovy.json.JsonOutput.toJson(data)
            }])
        } else if (problem == 'missing packaged text') {
            rewriteProduct(root, [:], [:], ['render/10-order.render.groovy'])
        } else {
            rewriteProduct(root, [:], ['package.yaml': { text ->
                def data = new groovy.yaml.YamlSlurper().parseText(text)
                if (problem == 'identity') data.id = 'impostor'
                else if (problem == 'runtime') data.runtime = '99'
                else if (problem == 'provided contract') data.requiresContracts = [missing: [artifact: 'example:missing:1.0', sha256: '0' * 64, types: ['example.Missing']]]
                else throw new AssertionError('Unknown problem ' + problem)
                groovy.json.JsonOutput.toJson(data)
            }])
        }
        repin(root, 'application')
        cachePinned(root, 'application')
    }
    private void cachePinned(File source, String role) {
        File archive = new File(checkout, '.schelm/packages/' + pins().getProperty(role + '.sha256') + '/product.zip')
        archive.parentFile.mkdirs()
        archive.bytes = source.bytes
    }
    private void repin(File artifact, String role) {
        Properties lock = readPin(role)
        lock.setProperty(role + '.sha256', HexFormat.of().formatHex(MessageDigest.getInstance('SHA-256').digest(artifact.bytes)))
        writePin(role, lock)
    }
    private Properties pins() {
        Properties all = readPin('application')
        all.putAll(readPin('operator'))
        all
    }
    private Properties readPin(String role) {
        Properties lock = new Properties()
        pin(role).withReader('UTF-8') { lock.load(it) }
        lock
    }
    private void writePin(String role, Properties lock) {
        pin(role).withWriter('UTF-8') { lock.store(it, null) }
    }
    private File pin(String role) {
        new File(checkout, role == 'application' ? 'locks/test/deployments/acme-order.lock' : 'locks/test/operations/default.lock')
    }
    private File remoteProduct(String module) {
        new File(repository, "io/schelm/$module/0.1.0-SNAPSHOT/$module-0.1.0-SNAPSHOT.zip")
    }
    private File cacheProduct(String role) {
        File found
        new File(checkout, '.schelm/packages').eachFileRecurse { file ->
            if (file.name == 'product.zip' && file.parentFile.name == pins().getProperty(role + '.sha256')) found = file
        }
        assert found != null
        found
    }
    private static io.schelm.distribution.ProductDescriptor productDescriptor(ZipFile archive) {
        archive.getInputStream(archive.getEntry('package.yaml')).withCloseable {
            io.schelm.distribution.ProductDescriptor.read(it.bytes, 'HTTP fixture')
        }
    }
    private static List<String> jarEntries(JarInputStream jar) {
        def names = []
        for (def entry; (entry = jar.nextJarEntry) != null;) names.add(entry.name)
        names
    }
    private static void rewriteMember(File product, String role, Map<String, String> manifestEdits, Map<String, byte[]> added) {
        String member
        new ZipFile(product).withCloseable { member = productDescriptor(it).roleJar(role) }
        rewriteProduct(product, [:], [(member): { byte[] original ->
            def bytes = new ByteArrayOutputStream()
            new JarInputStream(new ByteArrayInputStream(original)).withCloseable { input ->
                def manifest = input.manifest
                if (manifest == null) manifest = new Manifest()
                manifestEdits.each { from, to ->
                    if (to.contains('Class-Path:')) manifest.mainAttributes.putValue('Class-Path', 'hidden.jar')
                }
                new JarOutputStream(bytes, manifest).withCloseable { output ->
                    for (def entry; (entry = input.nextJarEntry) != null;) {
                        output.putNextEntry(new JarEntry(entry.name)); output.write(input.readAllBytes()); output.closeEntry()
                    }
                    added.each { name, content -> output.putNextEntry(new JarEntry(name)); output.write(content); output.closeEntry() }
                }
            }
            bytes.toByteArray()
        }])
    }
    private static void rewriteProduct(File file, Map<String, String> replacements = [:], Map changes = [:], List<String> removed = []) {
        File temp = new File(file.parentFile, 'rewrite.zip')
        new ZipFile(file).withCloseable { input ->
            new ZipOutputStream(new FileOutputStream(temp)).withCloseable { output ->
                input.entries().each { entry ->
                    if (entry.name in removed) return
                    output.putNextEntry(new ZipEntry(entry.name))
                    byte[] content = input.getInputStream(entry).withCloseable { it.bytes }
                    if (entry.name == 'package.yaml') {
                        String text = new String(content, 'UTF-8')
                        replacements.each { from, to -> text = text.replace(from, to) }
                        content = text.getBytes('UTF-8')
                    }
                    if (changes.containsKey(entry.name)) {
                        def changed = changes[entry.name].call(entry.name.endsWith('.jar') ? content : new String(content, 'UTF-8'))
                        content = changed instanceof byte[] ? changed : changed.getBytes('UTF-8')
                    }
                    output.write(content); output.closeEntry()
                }
            }
        }
        Files.move(temp.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
    }
    private static void copyTree(File source, File target) {
        source.eachFileRecurse { file ->
            File destination = new File(target, source.toPath().relativize(file.toPath()).toString())
            if (file.directory) destination.mkdirs()
            else { destination.parentFile.mkdirs(); destination.bytes = file.bytes }
        }
    }
    private Map invoke(String command, List<String> options = []) {
        invokeIn(directory, checkout, command, options)
    }
    private static Map invokeIn(File directory, File checkout, String command, List<String> options = [], String stage = 'test') {
        File out = new File(directory, 'stdout')
        File err = new File(directory, 'stderr')
        Process process = new ProcessBuilder(JourneyJava.command() + ['-jar',
            System.getProperty('schelm.cli.jar'), command] + (options.contains('--operations') ? ['--checkout', checkout.absolutePath] : [checkout.absolutePath]) + (command in ['resolve', 'schemas'] ? ['-e', stage] : []) + options)
            .directory(directory).redirectOutput(out).redirectError(err).start()
        try {
            assert process.waitFor(45, TimeUnit.SECONDS)
            [exit: process.exitValue(), stdout: out.getText('UTF-8'), stderr: err.getText('UTF-8')]
        } finally { if (process.alive) process.destroyForcibly() }
    }
    private static List documents(String text) {
        text.split('(?m)^---$').findAll { !it.isBlank() }.collect { new YamlSlurper().parseText(it) }
    }
}
