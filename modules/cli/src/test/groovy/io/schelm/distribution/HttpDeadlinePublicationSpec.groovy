// SPDX-License-Identifier: Apache-2.0
package io.schelm.distribution

import io.schelm.cli.HttpDeadlineFailureLauncher
import io.schelm.cli.SchelmCli
import io.schelm.cli.invocation.ResolveHandler
import com.sun.net.httpserver.HttpServer
import spock.lang.Specification
import spock.lang.TempDir
import spock.lang.Timeout

import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Real resolver timeout through explicit resolve; no transport setting is added to the CLI. */
@Timeout(15)
class HttpDeadlinePublicationSpec extends Specification {
    @TempDir Path temporary

    def 'a stalled response body preserves reviewed checkout products and complete previous output'() {
        given:
        Path checkout = Files.createDirectory(temporary.resolve('checkout'))
        Files.writeString(checkout.resolve('schelm.yaml'), 'authored checkout configuration\n')
        Path models = Files.createDirectory(checkout.resolve('models'))
        Files.writeString(models.resolve('application.groovy'), 'throw new AssertionError("MODEL_EXECUTED")\n')
        Path app = product('application'), ops = product('operations')
        def prepared = pinProducts(checkout, app, ops)
        // Keep BOTH prepared products intact; only a missing raw archive forces HTTP retrieval.
        String hash = prepared.application().product().directory().fileName.toString()
        Files.delete(checkout.resolve(".schelm/packages/$hash/product.zip"))
        Path output = Files.createDirectory(temporary.resolve('output'))
        Files.createDirectory(output.resolve('nested'))
        Files.writeString(output.resolve('nested/previous.yaml'), 'previous complete publication\r\n')
        def beforeCheckout = snapshot(checkout), beforeOutput = snapshot(output)
        CountDownLatch bodySent = new CountDownLatch(1), finishResponse = new CountDownLatch(1)
        HttpServer server = HttpServer.create(new InetSocketAddress('127.0.0.1', 0), 0)
        server.createContext('/app') { exchange ->
            try {
                exchange.sendResponseHeaders(200, Files.size(app))
                exchange.responseBody.write(Files.readAllBytes(app), 0, 16)
                exchange.responseBody.flush()
                bodySent.countDown()
                finishResponse.await()
            } catch (IOException ignored) {
                // The timed-out client cancels this incomplete response.
            } finally { exchange.close() }
        }
        server.start()
        String remote = "http://127.0.0.1:${server.address.port}/app"
        def stdout = new ByteArrayOutputStream(), stderr = new ByteArrayOutputStream()
        boolean reachedModelPhase = false
        long started = System.nanoTime()

        when:
        int code
        try {
            code = SchelmCli.run(['resolve', checkout.toString()] as String[],
                new PrintStream(stdout), new PrintStream(stderr), [:], { selected -> new ResolveHandler(selected, { target ->
                    HttpDeadlineFailureLauncher.admit(target.cwd().resolve(target.target()), remote, ops.toString(),
                        PackageResolver.AdmissionAction.RESOLVE, Duration.ofSeconds(1))
                    reachedModelPhase = true
                    throw new IllegalStateException('MODEL_EXECUTED')
                }) })
        } finally {
            finishResponse.countDown()
            server.stop(0)
        }
        long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)

        then:
        code == 8
        bodySent.count == 0
        elapsed < 5000
        stdout.size() == 0
        stderr.toString('UTF-8').contains('Unexpected operation failure')
        !stderr.toString('UTF-8').contains('http://127.0.0.1')
        !stderr.toString('UTF-8').contains('MODEL_EXECUTED')
        !reachedModelPhase
        snapshot(checkout) == beforeCheckout
        snapshot(output) == beforeOutput
    }

    def 'fresh executable JVM returns TEMPORARY after stalled-body deadline and preserves output and reviewed inputs'() {
        given:
        Path checkout = Files.createDirectory(temporary.resolve('checkout'))
        Path app = product('application'), ops = product('operations')
        def prepared = pinProducts(checkout, app, ops)
        Files.delete(checkout.resolve('.schelm/packages/' + prepared.application().product().directory().fileName + '/product.zip'))
        Path output = Files.createDirectory(temporary.resolve('output'))
        Files.writeString(output.resolve('old'), 'previous complete publication')
        def beforeCheckout = snapshot(checkout), beforeOutput = snapshot(output)
        CountDownLatch finish = new CountDownLatch(1)
        HttpServer server = HttpServer.create(new InetSocketAddress('127.0.0.1', 0), 0)
        server.createContext('/app') { exchange ->
            try {
                exchange.sendResponseHeaders(200, Files.size(app))
                exchange.responseBody.write(Files.readAllBytes(app), 0, 16)
                exchange.responseBody.flush()
                finish.await()
            } catch (IOException ignored) { } finally { exchange.close() }
        }
        server.start()
        def launcher = HttpDeadlineFailureLauncher
        String classpath = [System.getProperty('schelm.cli.jar'), launcher.protectionDomain.codeSource.location.toURI().path].join(File.pathSeparator)
        File stdout = temporary.resolve('stdout').toFile(), stderr = temporary.resolve('stderr').toFile()

        when:
        def process = new ProcessBuilder(io.schelm.cli.JourneyJava.command() + ['-cp', classpath, launcher.name,
                'http://127.0.0.1:' + server.address.port + '/app', ops.toString(),
                'resolve', checkout.toString()])
                .redirectOutput(stdout).redirectError(stderr).start()
        process.outputStream.close()
        boolean completed = process.waitFor(10, TimeUnit.SECONDS)
        if (!completed) process.destroyForcibly()

        then:
        completed
        process.exitValue() == 8
        stdout.length() == 0
        stderr.text.contains('[RESOLUTION]')
        !stderr.text.contains('http://127.0.0.1')
        snapshot(checkout) == beforeCheckout
        snapshot(output) == beforeOutput
        !Files.exists(temporary.resolve('.output.schelm-staging'))
        !Files.exists(temporary.resolve('.output.schelm-backup'))

        cleanup:
        finish.countDown()
        server?.stop(0)
    }

    private static PackageResolver.Admission pinProducts(Path checkout, Path application, Path operator) {
        HttpDeadlineFailureLauncher.admit(checkout, null, operator.toString(), PackageResolver.AdmissionAction.WRITE_LOCK)
        HttpDeadlineFailureLauncher.admit(checkout, application.toString(), operator.toString(),
            PackageResolver.AdmissionAction.WRITE_LOCK)
    }

    private static Map<String, String> snapshot(Path directory) {
        Map<String, String> result = [:]
        Files.walk(directory).withCloseable { paths ->
            paths.forEach { path ->
                String key = directory.relativize(path).toString()
                result[key] = Files.isDirectory(path) ? '<directory>' : Base64.encoder.encodeToString(Files.readAllBytes(path))
            }
        }
        result
    }

    private Path product(String kind) {
        def inner = new ByteArrayOutputStream()
        new JarOutputStream(inner).withCloseable { jar ->
            (kind == 'application' ? ['example/App.class', 'example/Renderer.class'] : ['example/Ops.class']).each { name ->
                jar.putNextEntry(new JarEntry(name)); jar.write([0, 1] as byte[]); jar.closeEntry()
            }
        }
        String member = kind == 'application' ? 'lib/application.jar' : 'lib/operator.jar'
        def descriptor = [format: '1', representation: 'compiled', runtime: '1', kind: kind,
            id: kind == 'application' ? 'app' : 'ops', version: '1', jars: [member]]
        if (kind == 'application') descriptor.putAll(
            roots: [application: [type: 'example.App', jar: member]],
            preparation: [mode: 'trivial'],
            renderer: [type: 'example.Renderer', jar: member])
        else descriptor.roots = [environment: [type: 'example.Ops', jar: member]]

        Path path = temporary.resolve("${kind}.zip")
        new ZipOutputStream(Files.newOutputStream(path)).withCloseable { zip ->
            zip.putNextEntry(new ZipEntry('package.yaml'))
            zip.write(ProductDescriptor.fromStruct(descriptor, 'test fixture').yaml()); zip.closeEntry()
            zip.putNextEntry(new ZipEntry(member)); zip.write(inner.toByteArray()); zip.closeEntry()
        }
        path
    }
}
