// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli

import com.sun.net.httpserver.HttpServer
import io.schelm.distribution.*
import io.schelm.targets.yaml.ManifestYaml
import javax.net.ssl.SSLContext
import java.time.Duration
import java.util.concurrent.atomic.AtomicReference
import java.util.function.Function
import spock.lang.*
import java.nio.file.*
import java.nio.file.attribute.PosixFilePermissions
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

/** Fresh packaged processes; all negative rows reuse immutable producer products and TLS material. */
class RepositoryAuthenticationExecutableSpec extends Specification {
    private static final String USER = 'SYNTHETIC_USER_111', PASS = 'SYNTHETIC_PASSWORD_111:p'
    private static final String ROTATED = 'SYNTHETIC_ROTATED_111:p'
    private static final List<String> CANARIES = [USER, PASS, ROTATED, USER + ':' + PASS, USER + ':' + ROTATED,
            Base64.encoder.encodeToString((USER + ':' + PASS).bytes), Base64.encoder.encodeToString((USER + ':' + ROTATED).bytes)]
    @Shared @TempDir Path shared
    @Shared RepositoryHttpsFixture.Material material
    @Shared File fixture
    @Shared Set<String> scanned = Collections.synchronizedSet(new HashSet<>())
    @TempDir File directory
    RepositoryHttpsFixture peer
    File checkout

    def setupSpec() {
        material = RepositoryHttpsFixture.material(shared.resolve('tls'))
        fixture = new File(System.getProperty('schelm.cli.fixtures'), 'order')
    }

    def setup() {
        peer = new RepositoryHttpsFixture(material)
        ['order-package', 'ops-package'].each { name ->
            peer.products['/repository/schelm/' + mavenPath(name)] = product(name).toPath()
        }
        checkout = new File(directory, 'checkout')
        checkout.mkdirs()
        copyTree(new File(fixture, 'models'), new File(checkout, 'models'))
        copyTree(new File(fixture, 'packages'), new File(checkout, 'packages'))
        ResolvedFixture.copyConfig(fixture.toPath(), checkout.toPath())
        File descriptor = new File(checkout, 'schelm.yaml')
        descriptor.text = descriptor.text.replace('location: packages/order-package-0.1.0-SNAPSHOT.zip',
                'location: maven:io.schelm:order-package:0.1.0-SNAPSHOT') + 'repository: ' + peer.scope() + '\n'
        File project = new File(checkout, 'ops.schelm.yaml')
        project.text = project.text.replace('location: packages/ops-package-0.1.0-SNAPSHOT.zip',
                'location: maven:io.schelm:ops-package:0.1.0-SNAPSHOT') + 'repository: ' + peer.scope() + '\n'
    }

    def cleanup() {
        peer?.close()
        // Credential input files are intentional caller inputs outside the retained checkout.
        if (checkout?.exists()) scanTree(checkout)
        File output = new File(directory, 'output')
        if (output.exists()) scanTree(output)
    }

    def 'one trusted HTTPS repository receives exact Basic bytes for both Maven products using #channels references'() {
        given:
        List<String> flags = binding(channels)

        when:
        def result = invoke('resolve', flags)

        then:
        result.exit == 0
        result.stdout.empty
        peer.requests*.path.toSet() == ['/repository/schelm/' + mavenPath('order-package'), '/repository/schelm/' + mavenPath('ops-package')] as Set
        peer.requests*.authorization == [header(PASS), header(PASS)]
        !new File(checkout, 'locks').exists()
        new File(checkout, '.schelm/resolutions.properties').file

        where:
        channels << ['env/env', 'file/file', 'env/file', 'file/env']
    }

    def 'ordinary percent-encoded artifact retrieval and cache-only consumption remain anonymous'() {
        given:
        String encoded = '/repository/schelm/encoded%20application.zip'
        peer.products[encoded] = product('order-package').toPath()
        File descriptor = new File(checkout, 'schelm.yaml')
        descriptor.text = descriptor.text.replace('maven:io.schelm:order-package:0.1.0-SNAPSHOT', peer.origin() + encoded)

        when:
        def resolved = invoke('resolve', [])

        then:
        resolved.exit == 0
        resolved.stdout.empty
        peer.requests*.path.toSet() == [encoded, '/repository/schelm/' + mavenPath('ops-package')] as Set
        peer.requests.every { it.authorization() == null }

        when:
        def reviewed = treeDigests(new File(checkout, '.schelm'))
        peer.requests.clear()
        peer.close()
        def rendered = invoke('render', ['-s', 'test'])
        def schemas = invoke('schemas', [])

        then:
        rendered.exit == 0
        !rendered.stdout.empty
        schemas.exit == 0
        schemas.stdout.empty
        peer.requests.empty
        treeDigests(new File(checkout, '.schelm')) == reviewed

        when:
        removeApplicationArchive()
        def missingRender = invoke('render', ['-s', 'test'])
        def missingSchemas = invoke('schemas', [])

        then:
        missingRender.exit == 6
        missingSchemas.exit == 6
        missingRender.stdout.empty
        missingSchemas.stdout.empty
        peer.requests.empty
        !new File(checkout, 'locks').exists()
    }

    def 'release credentials reach the matching HTTPS source in a mixed source set'() {
        given:
        String scope = peer.scope()
        String publicPath = '/public/order.zip'
        peer.products[publicPath] = product('order-package').toPath()
        def members = ['secure', 'public', 'local']
        new File(checkout, 'schelm-repo.yaml').text = ManifestYaml.dump([
            stages: [test: [production: false]], operationsProjects: [platform: [project: 'ops.schelm.yaml', profile: 'default']],
            releases: [records: [selection: 'release.yaml', members: members]],
            deployments: members.collectEntries { [(it): [descriptor: "${it}.yaml".toString(), operationsContext: 'platform']] }
        ])
        members.each { name ->
            new File(checkout, "${name}.yaml").text = ManifestYaml.dump([
                deploymentId: name, models: [application: "models/${name}.yaml".toString()]
            ])
        }
        File project = new File(checkout, 'ops.schelm.yaml')
        project.text = project.text.replace('maven:io.schelm:ops-package:0.1.0-SNAPSHOT', 'packages/ops-package-0.1.0-SNAPSHOT.zip')
        def release = [version: '0.1.0-SNAPSHOT', repository: scope, members: [
            secure: [id: 'order-service', module: 'io.schelm:order-package'],
            public: [id: 'order-service', location: peer.origin() + '/public/encoded%20order.zip'],
            local: [id: 'order-service', location: 'packages/order-package-0.1.0-SNAPSHOT.zip']
        ]]
        File selection = new File(checkout, 'release.yaml')
        selection.text = ManifestYaml.dump(release)
        List<String> target = ['--checkout', checkout.absolutePath, '--release', 'records']

        when:
        def badSource = invoke('resolve', target + binding('env/env'), [:], true, false)

        then:
        badSource.exit == 3
        peer.requests.empty
        !new File(checkout, '.schelm').exists()

        when:
        release.members.public.location = peer.origin() + publicPath
        selection.text = ManifestYaml.dump(release)
        def unmatched = invoke('resolve', target + binding('env/env').collect { it == scope ? peer.origin() + '/unused/' : it },
            [:], true, false)

        then:
        unmatched.exit == 3
        peer.requests.empty
        !new File(checkout, '.schelm').exists()

        when:
        def resolved = invoke('resolve', target + binding('env/env'), [:], true, false)

        then:
        resolved.exit == 0
        resolved.stdout.empty
        resolved.stderr.contains('with 3 members')
        peer.requests*.path == ['/repository/schelm/' + mavenPath('order-package'), publicPath]
        peer.requests*.authorization == [header(PASS), null]
    }

    def 'an active credential binding rejects percent-encoded original artifact or Maven-base syntax before requests'() {
        given:
        File descriptor = new File(checkout, 'schelm.yaml')
        if (location == 'artifact')
            descriptor.text = descriptor.text.replace('maven:io.schelm:order-package:0.1.0-SNAPSHOT', peer.scope() + 'encoded%20application.zip')
        else descriptor.text = descriptor.text.replace('repository: ' + peer.scope(), 'repository: ' + peer.scope() + 'encoded%20base/')

        when:
        def result = invoke('resolve', binding('env/env'))

        then:
        result.exit == 3
        result.stdout.empty
        peer.requests.empty
        !new File(checkout, '.schelm').exists()

        where:
        location << ['artifact', 'Maven base']
    }

    def 'JAVA_TOOL_OPTIONS debug injection is suppressed at executable transport initialization'() {
        given:
        peer.mode = 'malformed length'
        peer.reflected = CANARIES.join(' ')
        String options = '-Djdk.httpclient.HttpClient.log=all -Djdk.internal.httpclient.debug=true -Djavax.net.debug=all'

        when:
        def result = invoke('resolve', binding('env/env') + ['-vv'], [JAVA_TOOL_OPTIONS: options])

        then:
        result.exit == 6
        result.stdout.empty
        result.stderr.contains('Picked up JAVA_TOOL_OPTIONS:')
        result.stderr.contains('bounded credential technical details')
        assertNoWireDebug(result.stderr)
        !peer.requests.empty
        peer.requests.every { it.authorization() == header(PASS) }
        !new File(checkout, 'locks').exists()
    }

    def 'help and version bypass orphan references without credentials requests or checkout access'() {
        when:
        def result = invoke('resolve', ['--repository-username-env', 'MISSING_REFERENCE', flag], [:], true, false)

        then:
        result.exit == 0
        !result.stdout.empty
        peer.requests.empty
        !new File(checkout, '.schelm').exists()

        where:
        flag << ['--help', '--version']
    }

    def 'binding configuration and missing credential input fail before network and preserve reviewed state'() {
        given:
        seedWarm()
        Map lock = treeDigests(new File(checkout, 'locks'))
        removeApplicationArchive()
        Map<String, String> cacheBefore = treeDigests(new File(checkout, '.schelm'))
        List<String> flags = switch (problem) {
            case 'orphan' -> ['--repository-username-env', 'USER_111']
            case 'incomplete' -> ['--repository-auth-scope', peer.scope(), '--repository-username-env', 'USER_111']
            case 'conflict' -> binding('env/env') + ['--repository-password-file', new File(directory, 'password').absolutePath]
            case 'zero match' -> ['--repository-auth-scope', peer.origin() + '/sibling/', '--repository-username-env', 'USER_111', '--repository-password-env', 'PASS_111']
            case 'missing username' -> ['--repository-auth-scope', peer.scope(), '--repository-username-env', 'MISSING_111', '--repository-password-env', 'PASS_111']
            case 'missing password' -> ['--repository-auth-scope', peer.scope(), '--repository-username-env', 'USER_111', '--repository-password-env', 'MISSING_111']
            case 'empty password' -> binding('env/env')
            default -> binding('env/file')
        }

        if (problem == 'malformed file') new File(directory, 'password').bytes = [0xc3, 0x28] as byte[]
        if (problem == 'symlink file') {
            File mounted = new File(directory, 'password')
            mounted.delete()
            Path target = directory.toPath().resolve('target-password')
            Files.writeString(target, PASS)
            Files.createSymbolicLink(mounted.toPath(), target)
        }

        when:
        def result = invoke('resolve', flags, problem == 'empty password' ? [PASS_111: ''] : [:])

        then:
        result.exit == (problem in ['missing username', 'missing password', 'empty password', 'malformed file', 'symlink file'] ? 4 : 3)
        result.stdout.empty
        peer.requests.empty
        treeDigests(new File(checkout, 'locks')) == lock
        treeDigests(new File(checkout, '.schelm')) == cacheBefore

        where:
        problem << ['orphan', 'incomplete', 'conflict', 'zero match', 'missing username', 'missing password', 'empty password', 'malformed file', 'symlink file']
    }

    def 'warm resolve never reads missing mounted inputs and render schemas remain offline'() {
        given:
        seedWarm()
        Map lock = treeDigests(new File(checkout, 'locks'))
        def flags = ['--repository-auth-scope', peer.scope(), '--repository-username-file', new File(directory, 'absent-user').absolutePath,
                     '--repository-password-file', new File(directory, 'absent-password').absolutePath]

        when:
        def resolved = invoke('resolve', flags)
        peer.close()
        def render = invoke('render', ['-s', 'test'])
        def schemas = invoke('schemas', [])

        then:
        resolved.exit == 0
        render.exit == 0
        schemas.exit == 0
        !render.stdout.empty
        schemas.stdout.empty
        peer.requests.empty
        treeDigests(new File(checkout, 'locks')) == lock
    }

    def 'unrelated selected #other Package receives no credential header'() {
        given:
        HttpServer anonymous = HttpServer.create(new InetSocketAddress('127.0.0.1', 0), 0)
        List<String> anonymousHeaders = Collections.synchronizedList([])
        anonymous.createContext('/ops.zip') { exchange ->
            anonymousHeaders.add(exchange.requestHeaders.getFirst('Authorization') ?: 'ANONYMOUS')
            exchange.sendResponseHeaders(200, product('ops-package').length())
            exchange.responseBody.withCloseable { Files.copy(product('ops-package').toPath(), it) }
            exchange.close()
        }
        anonymous.start()
        String location = other == 'local' ? 'packages/ops-package-0.1.0-SNAPSHOT.zip' : 'http://127.0.0.1:' + anonymous.address.port + '/ops.zip'
        File project = new File(checkout, 'ops.schelm.yaml')
        project.text = project.text.replace('maven:io.schelm:ops-package:0.1.0-SNAPSHOT', location)

        when:
        def result = invoke('resolve', binding('env/env'))

        then:
        result.exit == 0
        peer.requests.size() == 1
        peer.requests[0].authorization() == header(PASS)
        anonymousHeaders == (other == 'local' ? [] : ['ANONYMOUS'])

        cleanup:
        anonymous.stop(0)

        where:
        other << ['HTTP', 'local']
    }

    def 'standard TLS rejects #rejection even with an ambient hostname-disable request'() {
        given:
        File descriptor = new File(checkout, 'schelm.yaml')
        if (rejection == 'hostname') descriptor.text = descriptor.text.replace('https://localhost:', 'https://127.0.0.1:')
        String scope = rejection == 'hostname' ? peer.scope().replace('localhost', '127.0.0.1') : peer.scope()
        List<String> flags = ['--repository-auth-scope', scope, '--repository-username-env', 'USER_111', '--repository-password-env', 'PASS_111']

        when:
        def result = invoke('resolve', flags, [:], rejection != 'chain', true, ['-Djdk.internal.httpclient.disableHostnameVerification=true'])

        then:
        result.exit == 7
        result.stdout.empty
        peer.requests.empty
        !new File(checkout, 'locks').exists()

        where:
        rejection << ['chain', 'hostname']
    }

    def 'all redirect responses reject without following even on the same origin: #status'() {
        given:
        peer.mode = 'redirect ' + status

        when:
        def result = invoke('resolve', binding('env/env'))

        then:
        result.exit == 7
        result.stdout.empty
        peer.requests.size() == 1
        peer.requests[0].path() != '/repository/schelm/redirected.zip'
        result.stderr.contains('HTTP status=' + status)

        where:
        status << [300, 301, 302, 303, 304, 305, 307, 308]
    }

    def 'typed authenticated response #status preserves status catalog and lock cache output guarantees'() {
        given:
        seedWarm()
        Map lock = treeDigests(new File(checkout, 'locks'))
        removeApplicationArchive()
        Map<String, String> cacheBefore = treeDigests(new File(checkout, '.schelm'))
        File output = new File(directory, 'output')
        output.mkdir()
        new File(output, 'old').text = 'previous complete output'
        peer.mode = 'status ' + status
        peer.reflected = CANARIES.join(' ')

        when:
        def result = invoke('resolve', binding('env/env'))

        then:
        result.exit == expected
        result.stdout.empty
        result.stderr.contains('HTTP status=' + status)
        peer.requests.size() == 1
        treeDigests(new File(checkout, 'locks')) == lock
        output.list().toList() == ['old']
        new File(output, 'old').text == 'previous complete output'
        treeDigests(new File(checkout, '.schelm')) == cacheBefore
        !new File(checkout, '.schelm/packages').list().any { it.startsWith('.download-') }

        where:
        status | expected
        401    | 7
        403    | 7
        408    | 8
        429    | 8
        503    | 8
    }

    def 'credential rotation changes headers while reviewed pins reject changed remote bytes'() {
        given:
        seedWarm()
        Map lock = treeDigests(new File(checkout, 'locks'))
        new File(checkout, '.schelm').deleteDir()

        when:
        def rotated = invoke('resolve', binding('env/env'), [PASS_111: ROTATED])

        then:
        rotated.exit == 0
        peer.requests*.authorization == [header(ROTATED), header(ROTATED)]
        treeDigests(new File(checkout, 'locks')) == lock

        when:
        new File(checkout, '.schelm').deleteDir()
        peer.requests.clear()
        File changed = new File(directory, 'changed.zip')
        changed.bytes = product('order-package').bytes
        changed.append('changed')
        peer.products['/repository/schelm/' + mavenPath('order-package')] = changed.toPath()
        def rejected = invoke('resolve', binding('env/env'), [PASS_111: ROTATED])

        then:
        rejected.exit == 6
        rejected.stdout.empty
        treeDigests(new File(checkout, 'locks')) == lock
        peer.requests.size() == 1
        !new File(checkout, '.schelm/packages').list().any { it.startsWith('.download-') }
    }

    def 'malformed #response cannot disclose reflected credentials in #detail mode or ambient wire traces'() {
        given:
        peer.mode = 'malformed ' + response
        peer.reflected = CANARIES.join(' ')
        List<String> diagnostic = switch (detail) {
            case 'quiet' -> ['-q']
            case 'verbose' -> ['-v']
            case 'trace' -> ['-vv']
            case 'stacktrace' -> ['--stacktrace']
            default -> []
        }

        when:
        def result = invoke('resolve', binding('env/env') + diagnostic, detail == 'debug' ? [SCHELM_VERBOSITY: 'debug'] : [:], true, true,
                ['-Djdk.httpclient.HttpClient.log=all', '-Djdk.internal.httpclient.debug=true', '-Djavax.net.debug=all'])

        then:
        // A malformed length is an unchecked JDK parse error, while malformed status is an IOException.
        // Neither is relabelled by generic IOException inference as auth/network.
        result.exit == (response == 'status' ? 11 : 6)
        result.stdout.empty
        peer.requests.size() >= 1
        assertNoWireDebug(result.stderr)
        detail in ['default', 'quiet'] || result.stderr.contains('bounded credential technical details')
        !new File(checkout, 'locks').exists()

        where:
        [response, detail] << [['status', 'length'], ['default', 'quiet', 'verbose', 'debug', 'trace', 'stacktrace']].combinations()
    }

    def 'malformed #response callable control preserves the original JDK canary-bearing graph internally'() {
        given:
        peer.mode = 'malformed ' + response
        peer.reflected = CANARIES.join(' ')
        SSLContext previous = SSLContext.default
        SSLContext.setDefault(material.trustedClient())
        def auth = io.schelm.distribution.RepositoryAuthentication.binding(peer.scope(), 'USER_111', null, 'PASS_111', null,
                { name -> name == 'USER_111' ? USER : PASS } as Function)

        when:
        AuthenticatedTransferControl.download(URI.create(peer.scope() + 'artifact.zip'), directory.toPath().resolve('malformed.zip'), Duration.ofSeconds(5), auth)

        then:
        def failure = thrown(CredentialFailure)
        failure.kind() == CredentialFailure.Kind.TRANSFER
        // Examine in memory only. Fixed booleans avoid printing the canary-bearing Throwable to another sink.
        containsReflectedMessage(failure.cause)
        def cause = failure.cause
        StringWriter projected = new StringWriter()
        CredentialTechnicalDiagnostic.print(new RuntimeException(cause.message, failure), new PrintWriter(projected))
        assertClean(projected.toString())
        failure.cause.is(cause)

        cleanup:
        SSLContext.setDefault(previous)

        where:
        response << ['status', 'length']
    }

    private static boolean containsReflectedMessage(Throwable root) {
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<Throwable, Boolean>())
        List<Throwable> pending = [root]
        while (!pending.empty && seen.size() < 64) {
            Throwable current = pending.remove(0)
            if (!seen.add(current)) continue
            if (CANARIES.any { current.message?.contains(it) }) return true
            if (current.cause != null) pending.add(current.cause)
            pending.addAll(current.suppressed)
        }
        false
    }

    def 'local temporary cleanup cannot replace the original credential-owned malformed-protocol graph'() {
        given:
        peer.mode = 'malformed status'
        peer.reflected = CANARIES.join(' ')
        Path packages = checkout.toPath().resolve('.schelm/packages')
        peer.beforeResponse = { Files.setPosixFilePermissions(packages, PosixFilePermissions.fromString('r-x------')) }
        SSLContext previous = SSLContext.default
        SSLContext.setDefault(material.trustedClient())
        def auth = io.schelm.distribution.RepositoryAuthentication.binding(peer.scope(), 'USER_111', null, 'PASS_111', null,
                { name -> name == 'USER_111' ? USER : PASS } as Function)

        when:
        Path root = checkout.toPath()
        def app = new PackageResolver.PackagePin(new PackageResolver.Selection('app', '1', peer.scope() + 'app.zip'),
            null, root.resolve('locks/test/deployments/acme-order.lock'), 'acme-order', null)
        def ops = new PackageResolver.PackagePin(new PackageResolver.Selection('ops', '1', peer.scope() + 'ops.zip'),
            null, root.resolve('locks/test/operations/default.lock'), 'default', 'default')
        PackageResolver.admit(root, 'test', PackageResolver.LockPolicy.OPTIONAL, app, ops,
            PackageResolver.AdmissionAction.RESOLVE, auth, null)

        then:
        def failure = thrown(CredentialFailure)
        failure.kind() == CredentialFailure.Kind.TRANSFER
        containsReflectedMessage(failure.cause)
        failure.suppressed.any { it instanceof IOException }
        failure.cause.suppressed.any { it instanceof IOException }
        ExitClassification.classify(new OperationFailure(OperationFailure.Stage.RESOLUTION, failure)).status() == ExitStatus.OUTPUT
        def original = failure.cause
        def originalSuppressed = failure.suppressed.toList()
        StringWriter technical = new StringWriter()
        CredentialTechnicalDiagnostic.print(failure, new PrintWriter(technical))
        assertClean(technical.toString())
        failure.cause.is(original)
        failure.suppressed.toList() == originalSuppressed

        cleanup:
        if (Files.exists(packages)) Files.setPosixFilePermissions(packages, PosixFilePermissions.fromString('rwx------'))
        SSLContext.setDefault(previous)
    }

    def 'authenticated transport retains #mode body boundary and removes incomplete destination'() {
        given:
        peer.mode = mode
        SSLContext previous = SSLContext.default
        SSLContext.setDefault(material.trustedClient())
        Path destination = directory.toPath().resolve('transfer.zip')
        List<String> reads = []
        def auth = io.schelm.distribution.RepositoryAuthentication.binding(peer.scope(), 'USER_111', null, 'PASS_111', null,
                { name -> reads << name; name == 'USER_111' ? USER : PASS } as Function)

        when:
        AuthenticatedTransferControl.download(URI.create(peer.scope() + 'artifact.zip'), destination, Duration.ofSeconds(mode == 'stall' ? 3 : 10), auth)

        then:
        def failure = thrown(CredentialFailure)
        failure.kind() == CredentialFailure.Kind.TRANSFER
        failure.cause instanceof PackageTransferException
        failure.cause.kind() == kind
        ExitClassification.classify(new OperationFailure(OperationFailure.Stage.RESOLUTION, failure)).status() == status
        !Files.exists(destination)
        reads == ['USER_111', 'PASS_111']
        peer.requests*.authorization == [header(PASS)]
        mode != 'stall' || (peer.bodyStarted.count == 0 && peer.peerClosed.await(5, TimeUnit.SECONDS))

        cleanup:
        SSLContext.setDefault(previous)

        where:
        mode        | kind                                        | status
        'oversized' | PackageTransferException.Kind.ARCHIVE_LIMIT | ExitStatus.PACKAGE
        'truncated' | PackageTransferException.Kind.BODY          | ExitStatus.TEMPORARY
        'stall'     | PackageTransferException.Kind.TIMEOUT       | ExitStatus.TEMPORARY
    }

    def 'authenticated transfer interruption cancels the peer and preserves original interrupted fact'() {
        given:
        peer.mode = 'stall'
        SSLContext previous = SSLContext.default
        SSLContext.setDefault(material.trustedClient())
        Path destination = directory.toPath().resolve('interrupted.zip')
        def auth = io.schelm.distribution.RepositoryAuthentication.binding(peer.scope(), 'USER_111', null, 'PASS_111', null,
                { name -> name == 'USER_111' ? USER : PASS } as Function)
        AtomicReference<Throwable> captured = new AtomicReference<>()
        AtomicReference<Boolean> interrupted = new AtomicReference<>()
        Thread worker = Thread.startVirtualThread {
            try { AuthenticatedTransferControl.download(URI.create(peer.scope() + 'artifact.zip'), destination, Duration.ofSeconds(10), auth) }
            catch (Throwable failure) { captured.set(failure); interrupted.set(Thread.currentThread().isInterrupted()) }
        }

        when:
        assert peer.bodyStarted.await(5, TimeUnit.SECONDS)
        worker.interrupt()
        worker.join(5000)

        then:
        !worker.alive
        captured.get() instanceof CredentialFailure
        captured.get().cause instanceof PackageTransferException
        captured.get().cause.kind() == PackageTransferException.Kind.INTERRUPTED
        interrupted.get()
        ExitClassification.classify(new OperationFailure(OperationFailure.Stage.RESOLUTION, captured.get())).status() == ExitStatus.INTERRUPTED
        peer.peerClosed.await(5, TimeUnit.SECONDS)
        !Files.exists(destination)

        cleanup:
        worker?.interrupt()
        SSLContext.setDefault(previous)
    }

    def 'out-of-scope callable anonymous retrieval performs no credential read or header construction'() {
        given:
        HttpServer anonymous = HttpServer.create(new InetSocketAddress('127.0.0.1', 0), 0)
        List<String> headers = []
        anonymous.createContext('/artifact') { exchange ->
            headers << (exchange.requestHeaders.getFirst('Authorization') ?: 'ANONYMOUS')
            exchange.sendResponseHeaders(200, 3)
            exchange.responseBody.withCloseable { it.write([1, 2, 3] as byte[]) }
            exchange.close()
        }
        anonymous.start()
        def auth = io.schelm.distribution.RepositoryAuthentication.binding(peer.scope(), 'USER_111', null, 'PASS_111', null,
                { name -> throw new AssertionError('CREDENTIAL_READ_FOR_UNRELATED_DESTINATION') } as Function)
        Path destination = directory.toPath().resolve('anonymous.zip')

        when:
        AuthenticatedTransferControl.download(URI.create('http://127.0.0.1:' + anonymous.address.port + '/artifact'), destination, Duration.ofSeconds(5), auth)

        then:
        Files.readAllBytes(destination) == ([1, 2, 3] as byte[])
        headers == ['ANONYMOUS']
        peer.requests.empty

        cleanup:
        anonymous.stop(0)
    }

    def 'cross-origin redirect does not contact or forward to another HTTP destination'() {
        given:
        HttpServer other = HttpServer.create(new InetSocketAddress('127.0.0.1', 0), 0)
        List<String> headers = []
        other.createContext('/') { exchange -> headers << exchange.requestHeaders.toString(); exchange.sendResponseHeaders(200, -1); exchange.close() }
        other.start()
        peer.mode = 'redirect 302'
        peer.redirect = 'http://127.0.0.1:' + other.address.port + '/artifact.zip'

        when:
        def result = invoke('resolve', binding('env/env'))

        then:
        result.exit == 7
        peer.requests.size() == 1
        headers.empty

        cleanup:
        other.stop(0)
    }

    private Map invoke(String command, List<String> flags, Map<String, String> overrides = [:], boolean trusted = true,
                       boolean includeCheckout = true, List<String> vmOptions = []) {
        List<String> trust = trusted ? ['-Djavax.net.ssl.trustStore=' + material.trustStore(), '-Djavax.net.ssl.trustStorePassword=fixture-password'] : []
        def arguments = JourneyJava.command() + trust + vmOptions + ['-jar', System.getProperty('schelm.cli.jar'), command] +
                (includeCheckout ? [checkout.absolutePath] : []) +
                (command in ['resolve', 'schemas'] ? ['-s', 'test'] : []) + flags
        File out = new File(directory, UUID.randomUUID().toString() + '.stdout'), err = new File(directory, UUID.randomUUID().toString() + '.stderr')
        ProcessBuilder builder = new ProcessBuilder(arguments.collect { it.toString() }).redirectOutput(out).redirectError(err)
        builder.environment().remove('SCHELM_VERBOSITY')
        if (command == 'resolve') builder.environment().putAll([USER_111: USER, PASS_111: PASS] + overrides)
        else {
            builder.environment().remove('USER_111')
            builder.environment().remove('PASS_111')
            builder.environment().putAll(overrides)
        }
        Process process = builder.start()
        process.outputStream.close()
        assert process.waitFor(30, TimeUnit.SECONDS) : 'packaged CLI did not finish'
        String stdout = out.getText('UTF-8'), stderr = err.getText('UTF-8')
        assertClean(stdout); assertClean(stderr)
        [exit: process.exitValue(), stdout: stdout, stderr: stderr]
    }

    private List<String> binding(String channels) {
        def selected = channels.split('/')
        File user = new File(directory, 'username'), pass = new File(directory, 'password')
        if (selected[0] == 'file') user.text = USER + '\r\n'
        if (selected[1] == 'file') pass.text = PASS + '\n'
        ['--repository-auth-scope', peer.scope(), '--repository-username-' + selected[0], selected[0] == 'env' ? 'USER_111' : user.absolutePath,
         '--repository-password-' + selected[1], selected[1] == 'env' ? 'PASS_111' : pass.absolutePath]
    }

    private void removeApplicationArchive() {
        String digest = HexFormat.of().formatHex(MessageDigest.getInstance('SHA-256').digest(product('order-package').bytes))
        assert new File(checkout, '.schelm/packages/' + digest + '/product.zip').delete()
    }

    private static Map<String, String> treeDigests(File root) {
        Map<String, String> digests = [:]
        root.eachFileRecurse { file ->
            if (file.file) digests[root.toPath().relativize(file.toPath()).toString()] =
                    HexFormat.of().formatHex(MessageDigest.getInstance('SHA-256').digest(file.bytes))
        }
        digests
    }

    private void seedWarm() {
        ResolvedFixture.copyState(fixture.toPath(), checkout.toPath())
    }

    private File product(String name) { new File(fixture, 'packages/' + name + '-0.1.0-SNAPSHOT.zip') }
    private static String mavenPath(String name) { 'io/schelm/' + name + '/0.1.0-SNAPSHOT/' + name + '-0.1.0-SNAPSHOT.zip' }
    private static String header(String pass) { 'Basic ' + Base64.encoder.encodeToString((USER + ':' + pass).bytes) }

    private static void copyTree(File source, File target) {
        source.eachFileRecurse { file ->
            File destination = new File(target, source.toPath().relativize(file.toPath()).toString())
            if (file.directory) destination.mkdirs()
            else { destination.parentFile.mkdirs(); destination.bytes = file.bytes }
        }
    }

    private void scanTree(File root) {
        root.eachFileRecurse { file -> if (file.file) scan(file.bytes) }
    }

    private void scan(byte[] bytes) {
        String digest = HexFormat.of().formatHex(MessageDigest.getInstance('SHA-256').digest(bytes))
        if (!scanned.add(digest)) return // Immutable repeated members need one canary scan per suite.
        assertClean(new String(bytes, 'ISO-8859-1'))
        if (bytes.length > 3 && bytes[0] == 80 && bytes[1] == 75) {
            new ZipInputStream(new ByteArrayInputStream(bytes)).withCloseable { zip ->
                for (def entry; (entry = zip.nextEntry) != null;) if (!entry.directory) scan(zip.readAllBytes())
            }
        }
    }

    private static void assertNoWireDebug(String text) {
        assert !(text =~ /(?i)authorization:/)
        assert !text.contains('Plaintext before ENCRYPTION')
        assert !text.contains('javax.net.ssl|DEBUG')
        assert !text.contains('HEADERS:')
        assert !text.contains('[HttpClient-')
    }

    private static void assertClean(String text) { assert CANARIES.every { !text.contains(it) } }
}
