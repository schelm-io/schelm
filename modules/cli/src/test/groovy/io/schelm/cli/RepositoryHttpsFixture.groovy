// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli

import javax.net.ssl.*
import java.nio.file.*
import java.security.KeyStore
import java.util.concurrent.*

/** Synthetic CA/leaf and raw HTTPS peer: also retains malformed protocol counterexamples. No real account. */
final class RepositoryHttpsFixture implements AutoCloseable {
    record Material(SSLContext context, Path trustStore, SSLContext trustedClient) {}
    record Request(String path, String authorization) {}
    final SSLServerSocket server
    final List<Request> requests = Collections.synchronizedList([])
    final List<SSLSocket> sockets = Collections.synchronizedList([])
    final Map<String, Path> products = new ConcurrentHashMap<>()
    volatile String mode = 'fixed'
    Closure<Void> beforeResponse = {}
    volatile String reflected = ''
    volatile String redirect = '/repository/schelm/redirected.zip'
    final CountDownLatch bodyStarted = new CountDownLatch(1)
    final CountDownLatch peerClosed = new CountDownLatch(1)
    private volatile boolean closed
    private final Thread listener

    RepositoryHttpsFixture(Material material) {
        server = (SSLServerSocket) material.context.serverSocketFactory.createServerSocket(0, 20, InetAddress.getByName('127.0.0.1'))
        listener = Thread.startVirtualThread {
            while (!closed) {
                try {
                    SSLSocket socket = (SSLSocket) server.accept()
                    sockets.add(socket)
                    Thread.startVirtualThread { serve(socket) }
                } catch (IOException ignored) { if (!closed) throw ignored }
            }
        }
    }

    String origin() { 'https://localhost:' + server.localPort }
    String scope() { origin() + '/repository/schelm/' }

    private void serve(SSLSocket socket) {
        try {
            socket.soTimeout = 10_000
            def input = socket.inputStream
            ByteArrayOutputStream request = new ByteArrayOutputStream()
            int state = 0
            while (request.size() < 16_384 && state != 4) {
                int next = input.read()
                if (next == -1) return
                request.write(next)
                state = switch (state) {
                    case 0 -> next == 13 ? 1 : 0
                    case 1 -> next == 10 ? 2 : 0
                    case 2 -> next == 13 ? 3 : 0
                    case 3 -> next == 10 ? 4 : 0
                    default -> 4
                }
            }
            String text = request.toString('US-ASCII')
            String path = text.readLines().first().split(' ')[1]
            String authorization = text.readLines().find { it.toLowerCase(Locale.ROOT).startsWith('authorization:') }?.substring('authorization:'.length())?.stripLeading()
            requests.add(new Request(path, authorization))
            beforeResponse.call()
            def output = socket.outputStream
            if (mode == 'malformed status') {
                output.write(('INVALID ' + reflected + '\r\n\r\n').getBytes('US-ASCII'))
            } else if (mode == 'malformed length') {
                output.write(('HTTP/1.1 200 OK\r\nContent-Length: ' + reflected + '\r\nConnection: close\r\n\r\n').getBytes('US-ASCII'))
            } else if (mode.startsWith('redirect ')) {
                output.write(('HTTP/1.1 ' + mode.substring(9) + ' Redirect\r\nLocation: ' + redirect + '\r\nContent-Length: 0\r\nConnection: close\r\n\r\n').getBytes('US-ASCII'))
            } else if (mode.startsWith('status ')) {
                output.write(('HTTP/1.1 ' + mode.substring(7) + ' Rejected\r\nX-Synthetic: ' + reflected + '\r\nContent-Length: 0\r\nConnection: close\r\n\r\n').getBytes('US-ASCII'))
            } else if (mode == 'oversized') {
                output.write('HTTP/1.1 200 OK\r\nContent-Length: 67108865\r\nConnection: close\r\n\r\n'.getBytes('US-ASCII'))
            } else if (mode in ['stall', 'truncated']) {
                output.write('HTTP/1.1 200 OK\r\nContent-Length: 100000\r\nConnection: close\r\n\r\nprefix'.getBytes('US-ASCII'))
                output.flush()
                bodyStarted.countDown()
                if (mode == 'stall') {
                    while (input.read() != -1) {}
                    peerClosed.countDown()
                }
            } else {
                Path product = products[path]
                if (product == null) {
                    output.write('HTTP/1.1 404 Missing\r\nContent-Length: 0\r\nConnection: close\r\n\r\n'.getBytes('US-ASCII'))
                } else {
                    output.write(('HTTP/1.1 200 OK\r\nContent-Length: ' + Files.size(product) + '\r\nConnection: close\r\n\r\n').getBytes('US-ASCII'))
                    Files.copy(product, output)
                }
            }
            output.flush()
        } catch (IOException ignored) {
            // TLS rejection and deliberate body cancellation close this synthetic peer.
            if (mode == 'stall') peerClosed.countDown()
        } finally { socket.close(); sockets.remove(socket) }
    }

    void close() {
        closed = true
        server.close()
        synchronized (sockets) { sockets.toList().each { it.close() } }
        listener.join(1000)
    }

    static Material material(Path directory) {
        Files.createDirectories(directory)
        Path ca = directory.resolve('ca.p12'), leaf = directory.resolve('leaf.p12'), trust = directory.resolve('trust.p12')
        Path rootCertificate = directory.resolve('ca.pem'), request = directory.resolve('leaf.csr'), signed = directory.resolve('leaf.pem')
        keytool(directory, '-genkeypair', '-alias', 'ca', '-keyalg', 'RSA', '-keysize', '2048', '-dname', 'CN=ScHelm Synthetic Test CA',
                '-validity', '3', '-ext', 'bc=ca:true', '-keystore', ca.toString(), '-storetype', 'PKCS12')
        keytool(directory, '-exportcert', '-rfc', '-alias', 'ca', '-keystore', ca.toString(), '-file', rootCertificate.toString())
        keytool(directory, '-genkeypair', '-alias', 'leaf', '-keyalg', 'RSA', '-keysize', '2048', '-dname', 'CN=localhost',
                '-validity', '3', '-keystore', leaf.toString(), '-storetype', 'PKCS12')
        keytool(directory, '-certreq', '-alias', 'leaf', '-keystore', leaf.toString(), '-file', request.toString())
        keytool(directory, '-gencert', '-rfc', '-alias', 'ca', '-keystore', ca.toString(), '-infile', request.toString(), '-outfile', signed.toString(),
                '-validity', '3', '-ext', 'SAN=dns:localhost', '-ext', 'KU=digitalSignature,keyEncipherment', '-ext', 'EKU=serverAuth')
        keytool(directory, '-importcert', '-noprompt', '-alias', 'ca', '-keystore', leaf.toString(), '-file', rootCertificate.toString())
        keytool(directory, '-importcert', '-noprompt', '-alias', 'leaf', '-keystore', leaf.toString(), '-file', signed.toString())
        keytool(directory, '-importcert', '-noprompt', '-alias', 'ca', '-keystore', trust.toString(), '-storetype', 'PKCS12', '-file', rootCertificate.toString())
        KeyStore store = KeyStore.getInstance('PKCS12')
        Files.newInputStream(leaf).withCloseable { store.load(it, 'fixture-password'.toCharArray()) }
        KeyManagerFactory manager = KeyManagerFactory.getInstance(KeyManagerFactory.defaultAlgorithm)
        manager.init(store, 'fixture-password'.toCharArray())
        SSLContext context = SSLContext.getInstance('TLS')
        context.init(manager.keyManagers, null, null)
        KeyStore trusted = KeyStore.getInstance('PKCS12')
        Files.newInputStream(trust).withCloseable { trusted.load(it, 'fixture-password'.toCharArray()) }
        TrustManagerFactory trustManager = TrustManagerFactory.getInstance(TrustManagerFactory.defaultAlgorithm)
        trustManager.init(trusted)
        SSLContext client = SSLContext.getInstance('TLS')
        client.init(null, trustManager.trustManagers, null)
        new Material(context, trust, client)
    }

    private static void keytool(Path directory, String... arguments) {
        Path log = directory.resolve('keytool-' + UUID.randomUUID().toString() + '.log')
        def process = new ProcessBuilder(([Path.of(System.getProperty('java.home'), 'bin', 'keytool').toString()] + arguments.toList()
                + ['-storepass', 'fixture-password', '-keypass', 'fixture-password']).collect { it.toString() })
                .directory(directory.toFile()).redirectErrorStream(true).redirectOutput(log.toFile()).start()
        boolean finished = process.waitFor(30, TimeUnit.SECONDS)
        if (!finished) process.destroyForcibly()
        assert finished : 'synthetic keytool preparation timed out'
        assert process.exitValue() == 0 : Files.readString(log)
    }
}
