// SPDX-License-Identifier: Apache-2.0
package io.schelm.distribution

import com.sun.net.httpserver.HttpServer
import spock.lang.Specification
import spock.lang.TempDir
import spock.lang.Timeout

import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Real HTTP bodies exercise retrieval limits before archive preparation or reviewed-lock replacement. */
@Timeout(20)
class PackageRetrievalSpec extends Specification {
    @TempDir Path temporary
    Path checkout
    Path app
    Path ops
    HttpServer server
    volatile String mode = 'chunked'
    Queue<String> requests = new ConcurrentLinkedQueue<>()
    CountDownLatch prematureBodyClosed = new CountDownLatch(1)
    volatile int advertisedBodyBytes, sentBodyBytes

    def setup() {
        checkout = Files.createDirectory(temporary.resolve('checkout'))
        app = product('application')
        ops = product('operations')
        server = HttpServer.create(new InetSocketAddress('127.0.0.1', 0), 0)
        server.createContext('/') { exchange ->
            requests.add(exchange.requestURI.path)
            try {
                byte[] content = Files.readAllBytes(exchange.requestURI.path == '/app' ? app : ops)
                if (mode == 'header oversize') {
                    exchange.sendResponseHeaders(200, ProductArchive.MAX_ARCHIVE_BYTES + 1)
                } else if (mode == 'truncated') {
                    advertisedBodyBytes = content.length + 10
                    exchange.sendResponseHeaders(200, advertisedBodyBytes)
                    sentBodyBytes = content.length.intdiv(2)
                    exchange.responseBody.write(content, 0, sentBodyBytes)
                    exchange.responseBody.flush()
                } else {
                    exchange.sendResponseHeaders(200, 0) // Chunked: no Content-Length hint.
                    if (mode == 'chunked oversize') {
                        byte[] buffer = new byte[65536]
                        for (long sent = 0; sent <= ProductArchive.MAX_ARCHIVE_BYTES; sent += buffer.length)
                            exchange.responseBody.write(buffer)
                    } else exchange.responseBody.write(content)
                }
            } catch (IOException ignored) {
                // Oversize cancellation and deliberately truncated fixed-length bodies close the connection.
            } finally {
                exchange.close()
                if (mode == 'truncated') prematureBodyClosed.countDown()
            }
        }
        server.start()
    }

    def cleanup() { server?.stop(0) }

    def 'small chunked products remain supported without Content-Length'() {
        when:
        def selected = admit(application(url('/app')), operator(url('/ops')))
        byte[] receipt = Files.readAllBytes(checkout.resolve(".schelm/resolutions.properties"))
        server.stop(0)
        def replay = admit(application(url('/app')), operator(url('/ops')), PackageResolver.AdmissionAction.REPLAY)

        then:
        requests.toList() == ['/app', '/ops']
        selected.application().product().jars().every { it.isFile() }
        replay.application().product().directory() == selected.application().product().directory()
        Files.readAllBytes(checkout.resolve(".schelm/resolutions.properties")) == receipt
        !Files.exists(lock())
        noDownloads()
    }

    def 'local oversized files fail before copying or preparing any product'() {
        given:
        Path oversized = temporary.resolve('oversized.zip')
        new RandomAccessFile(oversized.toFile(), 'rw').withCloseable { it.setLength(ProductArchive.MAX_ARCHIVE_BYTES + 1) }

        when:
        admit(application(oversized.toString()), operator(ops.toString()))

        then:
        def failure = thrown(IllegalArgumentException)
        failureChain(failure.cause).any { it.message?.contains('Oversized Package archive') }
        !Files.exists(lock())
        !Files.exists(checkout.resolve('.schelm/resolutions.properties'))
        !Files.exists(checkout.resolve('.schelm/prepared'))
        noDownloads()
        Files.list(checkout.resolve('.schelm/packages')).withCloseable { it.findAny().empty }
    }

    def '#transfer fails without replacing the lock or promoting a partial archive/prepared tree'() {
        given:
        def selected = pinProducts()
        Map reviewed = reviewedPins()
        String hash = digest(app)
        Path cache = checkout.resolve('.schelm/packages').resolve(hash)
        Path prepared = selected.application().product().directory()
        deleteTree(cache)
        deleteTree(prepared)
        Path retainedOperator = selected.operations().product().jars().first().toPath()
        byte[] operatorBytes = Files.readAllBytes(retainedOperator)
        mode = transfer

        when:
        admit(application(url('/app')), operator(ops.toString()))

        then:
        def failure = thrown(IllegalArgumentException)
        failureChain(failure).any { it.message?.contains(expected) }
        if (transfer == 'truncated') {
            assert prematureBodyClosed.await(2, TimeUnit.SECONDS)
            assert sentBodyBytes > 0 && sentBodyBytes < advertisedBodyBytes
            assert failure.cause instanceof PackageTransferException
            assert failure.cause.kind() == PackageTransferException.Kind.BODY
            assert failure.cause.cause instanceof IOException
        }
        requests.toList() == ['/app']
        reviewedPins() == reviewed
        Files.readAllBytes(retainedOperator) == operatorBytes
        !Files.exists(cache)
        !Files.exists(prepared)
        noDownloads()

        where:
        transfer           | expected
        'header oversize'   | 'Oversized Package archive'
        'chunked oversize'  | 'Oversized Package archive'
        'truncated'         | 'Cannot verify or publish Package evidence'
    }

    def 'a body stalled after valid headers and a chunk reaches the complete-transfer deadline without changing reviewed state'() {
        given:
        def selected = pinProducts()
        Map reviewed = reviewedPins()
        Map previous = preparedSnapshot()
        Path cache = checkout.resolve('.schelm/packages').resolve(digest(app))
        deleteTree(cache) // Keep both complete prepared products; only force App retrieval.
        def stalled = new StalledBody()
        long started = System.nanoTime()

        when:
        admit(application(stalled.uri().toString()), operator(ops.toString()), PackageResolver.AdmissionAction.RESOLVE, Duration.ofMillis(500))

        then:
        def failure = thrown(IllegalArgumentException)
        failure.cause instanceof PackageTransferException
        failure.cause.kind() == PackageTransferException.Kind.TIMEOUT
        stalled.sent.await(5, TimeUnit.SECONDS)
        stalled.disconnected.get(5, TimeUnit.SECONDS)
        Duration.ofNanos(System.nanoTime() - started).toMillis() < 5000
        reviewedPins() == reviewed
        preparedSnapshot() == previous
        !Files.exists(cache)
        noDownloads()

        cleanup:
        stalled?.close()
    }

    def 'interrupting a stalled body cancels the transfer and preserves the interrupt and reviewed state'() {
        given:
        pinProducts()
        Map reviewed = reviewedPins()
        Map previous = preparedSnapshot()
        Path cache = checkout.resolve('.schelm/packages').resolve(digest(app))
        deleteTree(cache)
        def stalled = new StalledBody()
        def outcome = new CompletableFuture<Map>()
        Thread caller = new Thread({
            try {
                admit(application(stalled.uri().toString()), operator(ops.toString()), PackageResolver.AdmissionAction.RESOLVE, Duration.ofSeconds(10))
                outcome.complete([unexpectedSuccess: true])
            } catch (Throwable failure) {
                outcome.complete([failure: failure, interrupted: Thread.currentThread().isInterrupted()])
            }
        }, 'stalled-package-caller')
        caller.start()

        when:
        assert stalled.sent.await(5, TimeUnit.SECONDS)
        caller.interrupt()
        Map result = outcome.get(5, TimeUnit.SECONDS)

        then:
        result.failure instanceof IllegalArgumentException
        result.failure.cause instanceof PackageTransferException
        result.failure.cause.kind() == PackageTransferException.Kind.INTERRUPTED
        result.failure.cause.cause instanceof InterruptedException
        result.interrupted
        stalled.disconnected.get(5, TimeUnit.SECONDS)
        reviewedPins() == reviewed
        preparedSnapshot() == previous
        !Files.exists(cache)
        noDownloads()

        cleanup:
        caller?.interrupt()
        caller?.join(1000)
        stalled?.close()
    }

    private Map preparedSnapshot() {
        Path root = checkout.resolve('.schelm/prepared')
        Files.walk(root).withCloseable { paths ->
            paths.filter { Files.isRegularFile(it) }.collect(java.util.stream.Collectors.toMap(
                { root.relativize(it).toString() }, { digest(it) }))
        }
    }

    /** Raw HTTP makes cancellation observable as EOF/reset after headers and a real first body chunk. */
    private static class StalledBody implements AutoCloseable {
        final ServerSocket listener = new ServerSocket(0, 1, InetAddress.getByName('127.0.0.1'))
        final CountDownLatch sent = new CountDownLatch(1)
        final CompletableFuture<Boolean> disconnected = new CompletableFuture<>()
        final AtomicReference<Socket> connection = new AtomicReference<>()
        final Thread peer

        StalledBody() {
            peer = new Thread({
                try (Socket socket = listener.accept()) {
                    connection.set(socket)
                    socket.soTimeout = 5000
                    def reader = new BufferedReader(new InputStreamReader(socket.inputStream, 'US-ASCII'))
                    for (String line; (line = reader.readLine()) != null && !line.empty;) { }
                    socket.outputStream.write(('HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\nConnection: close\r\n\r\n' +
                        '4\r\ntest\r\n').getBytes('US-ASCII'))
                    socket.outputStream.flush()
                    sent.countDown()
                    try { disconnected.complete(socket.inputStream.read() == -1) }
                    catch (SocketException ignored) { disconnected.complete(true) }
                } catch (Throwable failure) { disconnected.completeExceptionally(failure) }
            }, 'stalled-package-peer')
            peer.daemon = true
            peer.start()
        }
        URI uri() { URI.create("http://127.0.0.1:${listener.localPort}/app") }
        @Override void close() {
            connection.get()?.close()
            listener.close()
            peer.join(1000)
        }
    }

    private String url(String path) { "http://127.0.0.1:${server.address.port}$path" }
    private Path lock() { checkout.resolve('locks/test/deployments/orders.lock') }
    private Path operatorLock() { checkout.resolve('locks/test/operations/platform.lock') }
    private Map reviewedPins() { [application: digest(lock()), operator: digest(operatorLock())] }

    private PackageResolver.Admission admit(PackageResolver.Selection app, PackageResolver.Selection ops,
                                            PackageResolver.AdmissionAction action = PackageResolver.AdmissionAction.RESOLVE,
                                            Duration deadline = Duration.ofSeconds(60)) {
        def appPin = app == null ? null : new PackageResolver.PackagePin(app, null, lock(), 'orders', null)
        def opsPin = new PackageResolver.PackagePin(ops, null, operatorLock(),
            'platform', 'default')
        PackageResolver.admit(checkout, 'test', PackageResolver.LockPolicy.OPTIONAL, appPin, opsPin,
            action, null, { } as PackageResolver.BeforeLockWrite, deadline)
    }

    private PackageResolver.Admission pinProducts() {
        admit(null, operator(ops.toString()), PackageResolver.AdmissionAction.WRITE_LOCK)
        admit(application(app.toString()), operator(ops.toString()), PackageResolver.AdmissionAction.WRITE_LOCK)
    }
    private static PackageResolver.Selection application(String location) { new PackageResolver.Selection('app', '1', location) }
    private static PackageResolver.Selection operator(String location) { new PackageResolver.Selection('ops', '1', location) }
    private boolean noDownloads() {
        Path packages = checkout.resolve('.schelm/packages')
        !Files.exists(packages) || Files.list(packages).withCloseable { it.noneMatch { path -> path.fileName.toString().startsWith('.download-') } }
    }
    private static String digest(Path path) { HexFormat.of().formatHex(MessageDigest.getInstance('SHA-256').digest(Files.readAllBytes(path))) }
    private static void deleteTree(Path root) {
        Files.walk(root).withCloseable { paths -> paths.sorted(Comparator.reverseOrder()).forEach { Files.delete(it) } }
    }
    private Path product(String kind) {
        def inner = new ByteArrayOutputStream()
        new JarOutputStream(inner).withCloseable { jar ->
            (kind == 'application' ? ['example/App.class', 'example/Renderer.class'] : ['example/Ops.class']).each { name ->
                jar.putNextEntry(new JarEntry(name)); jar.write([0, 1] as byte[]); jar.closeEntry()
            }
        }
        String member = kind == 'application' ? 'lib/application.jar' : 'lib/operator.jar'
        Map descriptor = [format: '1', representation: 'compiled', runtime: '1', kind: kind,
            id: kind == 'application' ? 'app' : 'ops', version: '1', jars: [member]]
        if (kind == 'application') descriptor.putAll(
            roots: [application: [type: 'example.App', jar: member]],
            preparation: [mode: 'trivial'],
            renderer: [type: 'example.Renderer', jar: member])
        else descriptor.roots = [environment: [type: 'example.Ops', jar: member]]

        Path archive = temporary.resolve("${kind}.zip")
        new ZipOutputStream(Files.newOutputStream(archive)).withCloseable { zip ->
            zip.putNextEntry(new ZipEntry('package.yaml'))
            zip.write(ProductDescriptor.fromStruct(descriptor, 'test fixture').yaml())
            zip.closeEntry()
            zip.putNextEntry(new ZipEntry(member))
            zip.write(inner.toByteArray())
            zip.closeEntry()
        }
        archive
    }
    private static List<Throwable> failureChain(Throwable failure) {
        def failures = []
        for (Throwable current = failure; current != null && failures.size() < 12; current = current.cause) failures << current
        failures
    }

}
