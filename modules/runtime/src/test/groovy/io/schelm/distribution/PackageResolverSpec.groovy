// SPDX-License-Identifier: Apache-2.0
package io.schelm.distribution

import spock.lang.Specification
import spock.lang.TempDir

import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.security.MessageDigest
import java.util.jar.Attributes
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import java.util.jar.Manifest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

import static io.schelm.distribution.PackageResolver.AdmissionAction.*
import static io.schelm.distribution.PackageResolver.LockPolicy.*

/** Real ZIP products and invalid class bytes prove that preparation never evaluates Package code. */
class PackageResolverSpec extends Specification {
    @TempDir Path temporary
    Path checkout
    Path app
    Path ops

    def setup() {
        checkout = Files.createDirectory(temporary.resolve('checkout'))
        app = product('application')
        ops = product('operations')
    }

    Map descriptor(String kind) {
        def p = [format: '1', representation: 'compiled', runtime: '1', kind: kind,
            id: kind == 'application' ? 'sample-app' : 'sample-ops', version: '1.0']
        if (kind == 'application') p.putAll(
            jars: ['lib/app.jar', 'lib/renderer.jar', 'lib/private.jar'],
            roots: [application: [type: 'example.App', jar: 'lib/app.jar']],
            preparation: [mode: 'trivial'],
            renderer: [type: 'example.Renderer', jar: 'lib/renderer.jar'],
            scripts: [directory: 'render', entries: ['main.render.groovy'], helpers: ['Helpers.groovy']])
        else p.putAll(jars: ['lib/ops.jar'], roots: [environment: [type: 'example.Ops', jar: 'lib/ops.jar']])
        p
    }

    static byte[] yaml(Map input) { new org.yaml.snakeyaml.Yaml().dump(input).getBytes('UTF-8') }

    /** Apply a test mutation to one nested declaration, preserving invalid raw shapes. */
    static void change(Map tree, String path, Object value) {
        def tokens = path.tokenize('.')
        def parent = tree
        tokens[0..<-1].each { token ->
            if (!parent.containsKey(token)) parent[token] = [:]
            parent = parent[token]
        }
        if (value == null) parent.remove(tokens.last())
        else parent[tokens.last()] = value
    }

    static byte[] jar(Map<String, byte[]> content, String classPath = null, boolean sealed = false) {
        def bytes = new ByteArrayOutputStream()
        Manifest manifest = new Manifest()
        manifest.mainAttributes.put(Attributes.Name.MANIFEST_VERSION, '1.0')
        if (classPath != null) manifest.mainAttributes.put(Attributes.Name.CLASS_PATH, classPath)
        if (sealed) manifest.mainAttributes.put(Attributes.Name.SEALED, 'true')
        new JarOutputStream(bytes).withCloseable { output ->
            def manifestEntry = new JarEntry('META-INF/MANIFEST.MF'); manifestEntry.time = 0L
            output.putNextEntry(manifestEntry); manifest.write(output); output.closeEntry()
            content.each { name, value ->
                def entry = new JarEntry(name); entry.time = 0L
                output.putNextEntry(entry); output.write(value); output.closeEntry()
            }
        }
        bytes.toByteArray()
    }

    Map<String, byte[]> members(String kind) {
        kind == 'application' ? [
            'lib/app.jar': jar(['example/App.class': [0, 1] as byte[],
                'META-INF/schelm/package.properties': 'id=thin-id-must-not-override\nversion=99\napplicationType=thin.Wrong\n'.bytes]),
            'lib/renderer.jar': jar(['example/Renderer.class': [0, 1] as byte[]]),
            // An ordinary private library needs no Schelm descriptor.
            'lib/private.jar': jar(['private/library/Implementation.class': [0, 1] as byte[]]),
            'render/main.render.groovy': 'never evaluated'.bytes,
            'render/Helpers.groovy': 'never evaluated either'.bytes
        ] : ['lib/ops.jar': jar(['example/Ops.class': [0, 1] as byte[]])]
    }

    Path product(String kind, Map changes = [:], Map<String, byte[]> extras = [:], String suffix = '') {
        Map p = descriptor(kind)
        changes.each { k, v -> change(p, k, v) }
        Map<String, byte[]> content = members(kind)
        extras.each { k, v -> if (v == null) content.remove(k); else content[k] = v }
        content['package.yaml'] = (new String(yaml(p), 'UTF-8') + suffix).getBytes('UTF-8')
        archive(content)
    }
    Path archive(Map<String, byte[]> content, Map<String, byte[]> extras = [:]) {
        Path path = temporary.resolve("product-${UUID.randomUUID()}.zip")
        new ZipOutputStream(Files.newOutputStream(path)).withCloseable { output ->
            content.each { name, bytes ->
                def entry = new ZipEntry(name); entry.time = 0L
                if (extras.containsKey(name)) entry.extra = extras[name]
                output.putNextEntry(entry); output.write(bytes); output.closeEntry()
            }
        }
        path
    }
    PackageResolver.Selection application(String location = app.toString(), String id = 'sample-app', String version = '1.0') {
        new PackageResolver.Selection(id, version, location)
    }
    PackageResolver.Selection operator(String location = ops.toString()) {
        new PackageResolver.Selection('sample-ops', '1.0', location)
    }
    def resolve() { resolveSelection(application(), operator()) }

    def replay() {
        admit('test', PackageResolver.LockPolicy.OPTIONAL, appPin('orders'), operatorPin(), PackageResolver.AdmissionAction.REPLAY)
    }

    private PackageResolver.Admission resolveSelection(PackageResolver.Selection app, PackageResolver.Selection ops,
                                                        String repository = null, Path root = checkout) {
        PackageResolver.admit(root, 'test', PackageResolver.LockPolicy.OPTIONAL,
            new PackageResolver.PackagePin(app, repository, root.resolve('locks/test/deployments/orders.lock'), 'orders', null),
            new PackageResolver.PackagePin(ops, repository, root.resolve('locks/test/operations/platform.lock'), 'platform', 'default'),
            PackageResolver.AdmissionAction.RESOLVE, null, null)
    }

    private PackageResolver.Admission pinPair(PackageResolver.Selection app = application(), PackageResolver.Selection ops = operator(),
                                               String repository = null) {
        def appPin = new PackageResolver.PackagePin(app, repository, lock(), 'orders', null)
        def opsPin = new PackageResolver.PackagePin(ops, repository, lock('operations'), 'platform', 'default')
        admit('test', PackageResolver.LockPolicy.REQUIRED, null, opsPin, PackageResolver.AdmissionAction.WRITE_LOCK)
        admit('test', PackageResolver.LockPolicy.REQUIRED, appPin, opsPin, PackageResolver.AdmissionAction.WRITE_LOCK)
    }

    Path lock(String role = 'application') {
        role == 'application' ? appPin('orders').path() : operatorPin().path()
    }

    Path selectionIndex() { checkout.resolve('.schelm/resolutions.properties') }

    private Map reviewedPins() { [application: digest(lock()), operations: digest(lock('operations'))] }

    Properties pins(String role) {
        def p = new Properties()
        Files.newInputStream(lock(role)).withCloseable { p.load(it) }
        p
    }

    void alterPin(String role, String key, String value) {
        def p = pins(role)
        if (value == null) p.remove(key); else p[key] = value
        Files.newOutputStream(lock(role)).withCloseable { p.store(it, null) }
    }
    static String digest(Path path) { HexFormat.of().formatHex(MessageDigest.getInstance('SHA-256').digest(Files.readAllBytes(path))) }
    static void deleteTree(Path root) {
        if (!Files.exists(root, LinkOption.NOFOLLOW_LINKS)) return
        Files.walk(root).withCloseable { paths -> paths.sorted(Comparator.reverseOrder()).forEach { Files.delete(it) } }
    }

    def 'optional admission keeps #lockedRole proof binding and regenerates preparation from the verified ZIPs'() {
        given:
        def application = appPin('orders')
        def operator = operatorPin()
        def resolved = admit('test', PackageResolver.LockPolicy.OPTIONAL, application, operator)
        def owned = lockedRole == 'application' ? application : operator
        admit('test', PackageResolver.LockPolicy.OPTIONAL, lockedRole == 'application' ? application : null,
                operator, PackageResolver.AdmissionAction.WRITE_LOCK)
        byte[] reviewed = Files.readAllBytes(owned.path())
        deleteTree(checkout.resolve('.schelm/prepared'))
        Files.delete(app)
        Files.delete(ops)

        when:
        def replay = admit('test', PackageResolver.LockPolicy.OPTIONAL, application, operator, PackageResolver.AdmissionAction.REPLAY)

        then:
        resolved.application().proof() == PackageResolver.Proof.VERIFIED_LOCAL_SELECTION
        resolved.operations().proof() == PackageResolver.Proof.VERIFIED_LOCAL_SELECTION
        replay.lockPolicy() == PackageResolver.LockPolicy.OPTIONAL
        replay.stage() == 'test'
        [replay.application(), replay.operations()].each { proof ->
            assert Files.isDirectory(proof.product().directory())
            assert proof.descriptorSha256() == digest(proof.product().directory().resolve('package.yaml'))
            assert proof.product().memberDigests().keySet().contains('package.yaml')
            assert proof.lock() == (proof.product().descriptor().kind() == lockedRole ? checkout.relativize(owned.path()) : null)
        }
        replay.application().product().archiveSha256() == resolved.application().product().archiveSha256()
        replay.operations().product().archiveSha256() == resolved.operations().product().archiveSha256()

        when:
        String missing = replay.operations().product().archiveSha256()
        Files.delete(checkout.resolve('.schelm/packages/' + missing + '/product.zip'))
        admit('test', PackageResolver.LockPolicy.OPTIONAL, application, operator, PackageResolver.AdmissionAction.REPLAY)

        then:
        def failure = thrown(PackageVerificationException)
        failure.message.contains('Missing locally resolved Package archive for operations')
        Files.readAllBytes(owned.path()) == reviewed
        Files.isDirectory(replay.operations().product().directory())

        where:
        lockedRole << ['application', 'operations']
    }

    def 'required stage uses one shared Operations pin while upgrading only one Application pin'() {
        given:
        def policy = PackageResolver.LockPolicy.REQUIRED
        def write = PackageResolver.AdmissionAction.WRITE_LOCK
        def application = appPin('orders', 'prod')
        def billing = appPin('billing', 'prod')
        def operator = operatorPin('prod')

        when:
        admit('prod', policy, application, operator, write)

        then:
        def missingOperator = thrown(PackageVerificationException)
        missingOperator.message.contains('Missing required Operations lock locks/prod/operations/platform.lock')
        !Files.exists(application.path())

        when:
        admit('prod', policy, null, operator, write)
        admit('prod', policy, application, operator, write)
        admit('prod', policy, billing, operator, write)
        byte[] shared = Files.readAllBytes(operator.path())
        byte[] sibling = Files.readAllBytes(billing.path())
        Path newer = product('application', [version: '1.1'])
        def upgrade = appPin('orders', 'prod', this.application(newer.toString(), 'sample-app', '1.1'))
        admit('prod', policy, upgrade, operator)

        then:
        def stale = thrown(PackageVerificationException)
        stale.message.contains('Application lock locks/prod/deployments/orders.lock')
        stale.message.contains('application.version')

        when:
        def resolved = admit('prod', policy, upgrade, operator, write)

        then:
        resolved.application().product().descriptor().version() == '1.1'
        resolved.application().product().archiveSha256() == digest(newer)
        resolved.application().lock() == checkout.relativize(application.path())
        resolved.operations().lock() == checkout.relativize(operator.path())
        Files.readAllBytes(operator.path()) == shared
        Files.readAllBytes(billing.path()) == sibling
        admit('prod', policy, billing, operator, PackageResolver.AdmissionAction.REPLAY)
            .application().product().descriptor().version() == '1.0'
    }

    def 'an inaccessible optional Operations pin cannot fall back to a known local selection'() {
        given:
        def policy = PackageResolver.LockPolicy.OPTIONAL
        def operator = operatorPin()
        admit('test', policy, null, operator)
        admit('test', policy, null, operator, PackageResolver.AdmissionAction.WRITE_LOCK)
        Path directory = operator.path().parent
        def original = Files.getPosixFilePermissions(directory)
        Files.setPosixFilePermissions(directory, [] as Set)

        when:
        admit('test', policy, null, operator, PackageResolver.AdmissionAction.REPLAY)

        then:
        def inaccessible = thrown(PackageVerificationException)
        inaccessible.cause instanceof java.nio.file.AccessDeniedException

        cleanup:
        Files.setPosixFilePermissions(directory, original)
    }

    def 'a rejected pair publishes neither a local selection receipt nor a changed Application pin'() {
        given:
        def policy = PackageResolver.LockPolicy.OPTIONAL
        def write = PackageResolver.AdmissionAction.WRITE_LOCK
        def operator = operatorPin()
        def initial = appPin('orders')
        admit('test', policy, null, operator, write)
        admit('test', policy, initial, operator, write)
        byte[] prior = Files.readAllBytes(initial.path())
        Path rejected = product('application', [version: '1.1'], [
            'lib/private.jar': jar(['example/Ops.class': [0, 1] as byte[]])
        ])
        def next = application(rejected.toString(), 'sample-app', '1.1')

        when:
        admit('test', policy, appPin('unlocked', 'test', next), operator)

        then:
        def collision = thrown(IllegalArgumentException)
        collision.message.contains('Colliding class example/Ops.class')
        !Files.exists(checkout.resolve('.schelm/resolutions.properties'))

        when:
        admit('test', policy, appPin('orders', 'test', next), operator, write)

        then:
        thrown(IllegalArgumentException)
        Files.readAllBytes(initial.path()) == prior
        !Files.exists(checkout.resolve('.schelm/resolutions.properties'))
    }

    private PackageResolver.PackagePin appPin(String target, String stage = 'test', PackageResolver.Selection selected = application()) {
        new PackageResolver.PackagePin(selected, null, checkout.resolve("locks/$stage/deployments/${target}.lock"), target, null)
    }

    private PackageResolver.PackagePin operatorPin(String stage = 'test') {
        new PackageResolver.PackagePin(operator(), null, checkout.resolve("locks/$stage/operations/platform.lock"), 'platform', 'default')
    }

    private PackageResolver.Admission admit(String stage, PackageResolver.LockPolicy policy, PackageResolver.PackagePin application,
                                             PackageResolver.PackagePin operator, PackageResolver.AdmissionAction action = PackageResolver.AdmissionAction.RESOLVE) {
        PackageResolver.admit(checkout, stage, policy, application, operator, action, null, { } as PackageResolver.BeforeLockWrite)
    }

    def 'portable Maven build-metadata characters in member JAR names are preserved'() {
        given:
        app = product('application', [jars: ['lib/app.jar', 'lib/renderer.jar', 'lib/private+build.jar']],
            ['lib/private.jar': null, 'lib/private+build.jar': members('application')['lib/private.jar']])

        when:
        def selected = resolve().application().product()

        then:
        selected.jars()*.name == ['app.jar', 'renderer.jar', 'private+build.jar']
        Files.readAllBytes(selected.directory().resolve('lib/private+build.jar')) == members('application')['lib/private.jar']
    }

    def 'different Operator products satisfy the same finished Application with one exact contract artifact'() {
        given:
        byte[] contract = jar(['example/SharedFact.class': [0, 1] as byte[]])
        def artifact = 'example:shared:1.0'
        def anchors = ['example.SharedFact']
        def member = 'lib/shared-1.0.jar'
        app = product('application', [requiresContracts: [records: [
            artifact: artifact, types: anchors, sha256: contractDigest(contract)
        ]]])
        def declarations = [jars: ['lib/ops.jar', member], providesContracts: [records: [
            artifact: artifact, types: anchors, jar: member
        ]]]
        def standard = product('operations', declarations, [(member): contract])
        def custom = product('operations', declarations + [id: 'team-ops',
            'roots.environment.type': 'example.TeamOps'],
            [(member): contract, 'lib/ops.jar': jar(['example/TeamOps.class': [0, 2] as byte[]])])
        def candidate = Files.createDirectory(temporary.resolve('candidate'))

        when:
        def first = resolveSelection(application(), operator(standard.toString()))
        def second = resolveSelection(application(), new PackageResolver.Selection('team-ops', '1.0', custom.toString()), null, candidate)

        then:
        first.operations().product().descriptor().environmentType() == 'example.Ops'
        second.operations().product().descriptor().environmentType() == 'example.TeamOps'
        Files.mismatch(first.application().product().directory().resolve('package.yaml'),
            second.application().product().directory().resolve('package.yaml')) == -1
        [first, second].every {
            Files.readAllBytes(it.operations().product().directory().resolve(member)) == contract
        }
    }

    def 'a mismatched contract #mismatch leaves the deployment without a lock'() {
        given:
        byte[] compiled = jar(['example/SharedFact.class': [0, 1] as byte[]])
        byte[] offered = mismatch == 'digest' ? jar(['example/SharedFact.class': [0, 2] as byte[]]) : compiled
        def version = mismatch == 'coordinate' ? '1.1' : '1.0'
        def member = "lib/shared-${version}.jar".toString()
        app = product('application', [requiresContracts: [records: [
            artifact: 'example:shared:1.0', types: ['example.SharedFact'], sha256: contractDigest(compiled)
        ]]])
        ops = product('operations', [jars: ['lib/ops.jar', member], providesContracts: [records: [
            artifact: "example:shared:$version".toString(), jar: member,
            types: [mismatch == 'anchor' ? 'example.OtherFact' : 'example.SharedFact']
        ]]], [(member): offered])

        when:
        resolve()

        then:
        def failure = thrown(IllegalArgumentException)
        failureChain(failure)*.message.join(' ').toLowerCase(Locale.ROOT).contains(expected)
        !Files.exists(lock())
        !Files.exists(selectionIndex())

        where:
        mismatch     | expected
        'coordinate' | 'example:shared:1.1'
        'digest'     | 'digest'
        'anchor'     | 'contract anchor'
    }

    private static String contractDigest(byte[] bytes) {
        HexFormat.of().formatHex(MessageDigest.getInstance('SHA-256').digest(bytes))
    }

    def 'preparation preserves inner JAR bytes and uses outer descriptor authority without evaluating code'() {
        when:
        def result = pinPair()
        def prepared = result.application().product()

        then:
        prepared.jars()*.toPath() == ['lib/app.jar', 'lib/renderer.jar', 'lib/private.jar'].collect { prepared.directory().resolve(it) }
        prepared.role('applicationJar') == prepared.directory().resolve('lib/app.jar')
        prepared.role('rendererJar') == prepared.directory().resolve('lib/renderer.jar')
        prepared.metadata().id == 'sample-app'
        prepared.metadata().version == '1.0'
        prepared.metadata().modelClasses == [application: 'example.App']
        prepared.scriptDirectory() == prepared.directory().resolve('render')
        prepared.scriptEntries() == ['main.render.groovy']
        prepared.scriptHelpers() == ['Helpers.groovy']
        ['lib/app.jar', 'lib/renderer.jar', 'lib/private.jar'].every {
            Files.readAllBytes(prepared.directory().resolve(it)) == members('application')[it]
        }
        pins('application') == [format: '1', runtime: '1', lockFormat: '1', scope: 'application', target: 'orders',
            stage: 'test', 'application.id': 'sample-app', 'application.version': '1.0', 'application.sha256': digest(app)]
        pins('operations') == [format: '1', runtime: '1', lockFormat: '1', scope: 'operations', target: 'platform',
            stage: 'test', 'operations.id': 'sample-ops', 'operations.profile': 'default',
            'operations.version': '1.0', 'operations.sha256': digest(ops)]

        when:
        Map reviewed = reviewedPins()
        Files.delete(app)
        Files.delete(ops)
        def replay = this.replay()

        then:
        replay.application().product().directory() == prepared.directory()
        reviewedPins() == reviewed
    }

    def 'locked consumption requires reviewed pins before touching product locations'() {
        when:
        admit('test', PackageResolver.LockPolicy.REQUIRED, appPin('orders', 'test', application('missing-app.zip')),
            operatorPin(), PackageResolver.AdmissionAction.RESOLVE)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message.contains('Missing')
        failure.message.contains('locks/test/deployments/orders.lock')
        !Files.exists(checkout.resolve('.schelm/packages'))
    }

    def 'Maven layout and file locations retrieve identical product bytes under location-independent pins'() {
        given:
        Path repo = Files.createDirectory(temporary.resolve('repository'))
        for (def item : [[app, 'app'], [ops, 'ops']]) {
            Path target = repo.resolve("org/example/${item[1]}/1.0/${item[1]}-1.0.zip")
            Files.createDirectories(target.parent)
            Files.copy(item[0] as Path, target)
        }

        when:
        def first = pinPair(application('maven:org.example:app:1.0'), operator('maven:org.example:ops:1.0'), repo.toUri().toString())
        Map reviewed = reviewedPins()
        deleteTree(checkout.resolve('.schelm'))
        Files.copy(app, checkout.resolve('app.zip'))
        Files.copy(ops, checkout.resolve('ops.zip'))
        def next = resolveSelection(application('app.zip'), operator(checkout.resolve('ops.zip').toUri().toString()))

        then:
        next.application().product().jars()*.toPath() == first.application().product().jars()*.toPath()
        reviewedPins() == reviewed
    }

    def 'missing extra inconsistent or malformed lock fields are rejected: #key=#value'() {
        given:
        pinPair()
        alterPin(role, key, value)
        byte[] existing = Files.readAllBytes(lock(role))

        when:
        resolve()

        then:
        def failure = thrown(IllegalArgumentException)
        failureChain(failure).any { it.message?.contains(expected) }
        Files.readAllBytes(lock(role)) == existing

        where:
        role          | key                  | value    | expected
        'application' | 'application.sha256' | null     | 'Invalid fields'
        'operations'  | 'operations.sha256'  | null     | 'Invalid fields'
        'application' | 'supplier.sha256'    | '0' * 64 | 'Invalid fields'
        'application' | 'application.id'     | 'other'  | 'application.id'
        'operations'  | 'operations.version' | '2.0'    | 'operations.version'
        'application' | 'format'             | '99'     | 'format'
        'application' | 'runtime'            | '99'     | 'runtime'
        'application' | 'application.sha256' | 'A' * 64 | 'Invalid SHA-256'
        'operations'  | 'operations.sha256'  | 'short'  | 'Invalid SHA-256'
    }

    def 'duplicate lock keys fail without refreshing reviewed pins'() {
        given:
        pinPair()
        Files.writeString(lock(), '\napplication.id=sample-app\n', java.nio.file.StandardOpenOption.APPEND)
        byte[] existing = Files.readAllBytes(lock())

        when:
        resolve()

        then:
        def failure = thrown(IllegalArgumentException)
        failure.cause.message.contains("Duplicate property 'application.id'")
        Files.readAllBytes(lock()) == existing
    }

    def 'resolve checks changed #role source at the same #locator with #cache cache without repinning'() {
        given:
        Path source = role == 'application' ? app : ops
        String location = locator == 'file URL' ? source.toUri().toString() : source.toString()
        def appSelection = application(role == 'application' ? location : app.toString())
        def opsSelection = operator(role == 'operations' ? location : ops.toString())
        pinPair(appSelection, opsSelection)
        Map reviewed = reviewedPins()
        String expected = digest(source)
        Path replacement = product(role, [:], [:], '\n# rebuilt B\n')
        Files.copy(replacement, source, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        if (cache == 'cold') deleteTree(checkout.resolve('.schelm/packages'))

        when:
        resolveSelection(appSelection, opsSelection)

        then:
        def failure = thrown(PackageVerificationException)
        failure.message.contains(role + " Package 'sample-")
        failure.message.contains(source.toString())
        failure.message.contains('expected SHA-256 ' + expected)
        failure.message.contains('actual SHA-256 ' + digest(replacement))
        failure.message.contains('publish and select a new Package version')
        reviewedPins() == reviewed
        !Files.exists(checkout.resolve('.schelm/prepared').resolve(digest(replacement)))
        Files.list(checkout.resolve('.schelm/packages')).withCloseable { paths ->
            paths.noneMatch { it.fileName.toString().startsWith('.') }
        }

        where:
        [role, locator, cache] << [['application', 'operations'], ['path', 'file URL'], ['warm', 'cold']].combinations()
    }

    def 'the explicit write preserves the reviewed #role and verified cache at the same version'() {
        given:
        pinPair()
        Path source = role == 'application' ? app : ops
        String previous = digest(source)
        byte[] reviewed = Files.readAllBytes(lock(role))
        Path replacement = product(role, [:], [:], '\n# rebuilt B\n')
        Files.copy(replacement, source, java.nio.file.StandardCopyOption.REPLACE_EXISTING)

        when:
        def cached = replay()

        then:
        cached.application().product().archiveSha256() == pins('application')['application.sha256']
        cached.operations().product().archiveSha256() == pins('operations')['operations.sha256']

        when:
        admit('test', PackageResolver.LockPolicy.REQUIRED, role == 'application' ? appPin('orders') : null, operatorPin(),
            PackageResolver.AdmissionAction.WRITE_LOCK)

        then:
        def failure = thrown(PackageVerificationException)
        failure.message.contains('expected SHA-256 ' + previous)
        failure.message.contains('actual SHA-256 ' + digest(replacement))
        Files.readAllBytes(lock(role)) == reviewed
        Files.isRegularFile(checkout.resolve('.schelm/packages').resolve(previous).resolve('product.zip'))
        !Files.exists(checkout.resolve('.schelm/packages').resolve(digest(replacement)).resolve('product.zip'))

        where:
        role << ['application', 'operations']
    }

    def 'repeat resolve verifies unchanged sources but missing #role source requires explicit pinned replay'() {
        given:
        def original = pinPair()
        Map reviewed = reviewedPins()

        expect:
        resolve().application().product().directory() == original.application().product().directory()
        reviewedPins() == reviewed

        when:
        Files.delete(role == 'application' ? app : ops)
        resolve()

        then:
        def failure = thrown(PackageVerificationException)
        failure.message.contains('Cannot read local source for ' + role)
        failure.message.contains('complete verified ZIP')
        reviewedPins() == reviewed

        when:
        def replay = this.replay()

        then:
        replay.application().product().directory() == original.application().product().directory()
        replay.operations().product().directory() == original.operations().product().directory()
        reviewedPins() == reviewed

        where:
        role << ['application', 'operations']
    }

    def 'a paired pin write validates both finished products before publishing the Application lock'() {
        given:
        ops = product('operations', [id: 'wrong-ops'])

        when:
        admit('test', PackageResolver.LockPolicy.OPTIONAL, appPin('orders'), operatorPin(), PackageResolver.AdmissionAction.WRITE_LOCK)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message.contains('operationsPackage expected')
        !Files.exists(lock())
        !Files.exists(selectionIndex())
    }

    def 'cached whole-product bytes are hashed before preparation'() {
        given:
        resolve()
        Path cached = checkout.resolve('.schelm/packages').resolve(digest(app)).resolve('product.zip')
        Files.writeString(cached, 'not even a ZIP')

        when:
        replay()

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message.contains('Checksum mismatch')
    }

    def 'cold resolution rejects changed source bytes before interpreting replacement metadata'() {
        given:
        resolve()
        deleteTree(checkout.resolve('.schelm/packages'))
        Files.writeString(app, 'not even a ZIP')

        when:
        resolve()

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message.contains('Checksum mismatch')
    }

    def 'modified prepared inputs fail reuse instead of trusting an earlier successful extraction: #target'() {
        given:
        def selected = resolve()
        Files.writeString(selected.application().product().directory().resolve(target), 'modified after verification')

        when:
        replay()

        then:
        thrown(IllegalArgumentException)

        where:
        target << ['lib/app.jar', 'render/main.render.groovy', 'render/Helpers.groovy', 'package.yaml']
    }

    def 'extra prepared files and directories are not silently loaded or accepted: #target'() {
        given:
        def selected = resolve()
        Path unexpected = selected.application().product().directory().resolve(target)
        if (directory) Files.createDirectory(unexpected)
        else Files.writeString(unexpected, 'untracked')

        when:
        replay()

        then:
        thrown(IllegalArgumentException)

        where:
        target         | directory
        'lib/extra.jar' | false
        'render/extra.groovy' | false
        'extra'        | true
    }

    def 'prepared symlink replacement is rejected without following its target: #target'() {
        given:
        def selected = resolve()
        Path original = selected.application().product().directory().resolve(target)
        Path external = temporary.resolve('external')
        if (directory) Files.createDirectory(external)
        else Files.write(external, Files.readAllBytes(original))
        if (directory) deleteTree(original); else Files.delete(original)
        Files.createSymbolicLink(original, external)

        when:
        replay()

        then:
        thrown(IllegalArgumentException)
        Files.isSymbolicLink(original)

        where:
        target        | directory
        'lib/app.jar' | false
        'render'      | true
    }

    def 'whole prepared-root symlink is rejected'() {
        given:
        def selected = resolve()
        Path original = selected.application().product().directory()
        Path external = temporary.resolve('external-prepared')
        Files.move(original, external)
        Files.createSymbolicLink(original, external)

        when:
        replay()

        then:
        thrown(IllegalArgumentException)
        Files.isSymbolicLink(original)
    }

    def 'finished products enforce outer contracts before creating a lock: #changes'() {
        given:
        app = product('application', changes)

        when:
        resolve()

        then:
        def failure = thrown(IllegalArgumentException)
        failureChain(failure).any { it.message?.contains(expected) }
        !Files.exists(lock())
        !Files.exists(selectionIndex())

        where:
        changes                                              | expected
        [format: '99']                                       | 'format'
        [representation: 'source']                           | 'representation'
        [runtime: '99']                                      | 'runtime'
        [kind: 'library']                                    | 'kind'
        [id: 'wrong-app']                                    | 'applicationPackage expected'
        [version: '2.0']                                     | 'applicationPackage expected'
        ['roots.application.type': 'example.Absent']                   | 'applicationType'
        ['renderer.type': 'example.Absent']                  | 'renderEntryPoint'
        ['roots.environment.type': 'example.Absent', 'roots.environment.jar': 'lib/app.jar'] | 'Application cannot declare Operations roots'
        [dependencies: 'private:lib:1.0']                     | 'external name'
        ['roots.application.jar': 'lib/private.jar']                   | 'applicationType'
        ['renderer.jar': 'lib/app.jar']                          | 'renderEntryPoint'
        ['roots.application.jar': 'lib/absent.jar']                    | 'Role jar'
        [jars: ['lib/app.jar', 'lib/renderer.jar', 'lib/private.jar', 'lib/app.jar']] | 'declared path'
        [jars: ['lib/app.jar', 'lib/renderer.jar']]                 | 'membership'
        ['scripts.entries': ['absent.render.groovy']]               | 'membership'
        ['scripts.entries': ['invalid+name.render.groovy']]         | 'Script/helper path'
        ['scripts.entries': ['../escape.render.groovy']]            | 'archive path'
        ['scripts.entries': ['main.render.groovy', 'main.render.groovy']] | 'declared path'
    }

    def 'logical role is independent from a valid descriptor'() {
        when:
        resolveSelection(new PackageResolver.Selection('sample-ops', '1.0', ops.toString()), operator())

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message.contains('applicationPackage expected')
        !Files.exists(lock())
        !Files.exists(selectionIndex())
    }

    def 'duplicate descriptor keys fail before preparation is exposed'() {
        given:
        app = product('application', [:], [:], 'id: sample-app\n')

        when:
        resolve()

        then:
        def failure = thrown(IllegalArgumentException)
        failureChain(failure).any { it.message?.contains('Duplicate YAML mapping key') }
        !Files.exists(lock())
        !Files.exists(selectionIndex())
    }

    def 'a thin component JAR alone is not a complete Package'() {
        given:
        app = temporary.resolve('legacy.jar')
        Files.write(app, jar(['META-INF/schelm/package.properties': 'id=sample-app\nversion=1.0\n'.bytes]))

        when:
        resolve()

        then:
        thrown(IllegalArgumentException)
        !Files.exists(lock())
        !Files.exists(selectionIndex())
    }

    def 'target types must be present in the exact declared target member before Package execution'() {
        given:
        app = product('application', [renderer: [script: [:]], targets: [[jar: 'lib/private.jar', types: ['example.Target']]]],
            ['lib/private.jar': jar(['example/Target.class': [0, 1] as byte[]])])

        when:
        def resolved = resolve()

        then:
        resolved.application().product().targetOwners()['example.Target'].fileName.toString() == 'private.jar'
    }

    def 'a declared target member cannot borrow a type from a different product member'() {
        given:
        app = product('application', [renderer: [script: [:]], targets: [[jar: 'lib/renderer.jar', types: ['example.Target']]]],
            ['lib/private.jar': jar(['example/Target.class': [0, 1] as byte[]])])

        when:
        resolve()

        then:
        thrown(IllegalArgumentException)
        !Files.exists(lock())
        !Files.exists(selectionIndex())
    }

    def 'large inner manifests are bounded even with an understated inner ZIP size: #understate'() {
        given:
        def bytes = new ByteArrayOutputStream()
        new JarOutputStream(bytes).withCloseable { output ->
            output.putNextEntry(new JarEntry('META-INF/MANIFEST.MF'))
            output.write(('Manifest-Version: 1.0\r\n\r\n' + (0..10000).collect { "Name: part${it}\r\nX: value\r\n\r\n" }.join('')).bytes)
            output.closeEntry()
        }
        Path inner = temporary.resolve('large-manifest.jar')
        Files.write(inner, bytes.toByteArray())
        if (understate) patchDeclaredSize(inner, 'META-INF/MANIFEST.MF', 1)
        app = product('application', [:], ['lib/private.jar': Files.readAllBytes(inner)])

        when:
        resolve()

        then:
        thrown(IllegalArgumentException)
        !Files.exists(lock())
        !Files.exists(selectionIndex())

        where:
        understate << [false, true]
    }

    def 'all class definitions have one owner, including inside one product: #duplicate'() {
        given:
        app = product('application', [:], ['lib/private.jar': jar([(duplicate): [0, 1] as byte[]])])

        when:
        resolve()

        then:
        def failure = thrown(IllegalArgumentException)
        failureChain(failure).any { it.message?.contains(expected) }
        !Files.exists(lock())
        !Files.exists(selectionIndex())

        where:
        duplicate                                                   | expected
        'example/App.class'                                         | 'Colliding class'
        'example/Ops.class'                                         | 'Colliding class'
        'io/schelm/distribution/PackageResolver.class'    | 'provided runtime'
        'java/lang/String.class'                                    | 'provided runtime'
    }

    def 'malformed in-memory manifest is rejected as product data with its original parse cause'() {
        given:
        def bytes = new ByteArrayOutputStream()
        new JarOutputStream(bytes).withCloseable { output ->
            output.putNextEntry(new JarEntry('META-INF/MANIFEST.MF'))
            output.write('invalid manifest header without colon\n'.bytes)
            output.closeEntry()
        }
        app = product('application', [:], ['lib/private.jar': bytes.toByteArray()])

        when:
        resolve()

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Invalid inner JAR manifest'
        failure.cause instanceof IOException
        !Files.exists(lock())
        !Files.exists(selectionIndex())
    }

    def 'unsupported inner-JAR loading features fail before classloading: #expected'() {
        given:
        app = product('application', [:], ['lib/private.jar': jar(extra, classPath, sealed)])

        when:
        resolve()

        then:
        def failure = thrown(IllegalArgumentException)
        failureChain(failure).any { it.message?.contains(expected) }
        !Files.exists(lock())
        !Files.exists(selectionIndex())

        where:
        extra                                                        | classPath   | sealed | expected
        [:]                                                          | 'other.jar' | false  | 'Class-Path'
        ['META-INF/INDEX.LIST': 'JarIndex-Version: 1.0\n'.bytes]       | null        | false  | 'index'
        ['META-INF/versions/21/private/Extra.class': [0] as byte[]]      | null        | false  | 'Multi-release'
        ['META-INF/PRIVATE.SF': 'signature'.bytes]                      | null        | false  | 'Signed'
        ['META-INF/schelm/render/hidden.render.groovy': 'hidden executable copy'.bytes] | null | false | 'render'
        [:]                                                          | null        | true   | 'Sealed'
    }

    def 'duplicate physical inner-JAR resources remain an error without flattening'() {
        given:
        byte[] inner = jar(['one.txt': 'first'.bytes, 'two.txt': 'second'.bytes])
        inner = new String(inner, 'ISO-8859-1').replace('two.txt', 'one.txt').getBytes('ISO-8859-1')
        app = product('application', [:], ['lib/private.jar': inner])

        when:
        resolve()

        then:
        thrown(IllegalArgumentException)
        !Files.exists(lock())
        !Files.exists(selectionIndex())
    }

    def 'oversized descriptors are rejected before exposing a prepared product'() {
        given:
        app = product('application', [:], [:], '#' + ('x' * (64 * 1024)))

        when:
        resolve()

        then:
        thrown(IllegalArgumentException)
        !Files.exists(checkout.resolve('.schelm/prepared').resolve(digest(app)))
        !Files.exists(lock())
        !Files.exists(selectionIndex())
    }

    def 'outer archive entry-count limit is enforced before exposing a prepared product'() {
        given:
        Map<String, byte[]> extra = [:]
        (0..4096).each { extra["metadata/extra-${it}.txt".toString()] = new byte[0] }
        app = product('application', [:], extra)

        when:
        resolve()

        then:
        thrown(IllegalArgumentException)
        !Files.exists(checkout.resolve('.schelm/prepared').resolve(digest(app)))
        !Files.exists(lock())
        !Files.exists(selectionIndex())
    }

    def 'declared excessive expansion is rejected before extraction: #total'() {
        given:
        app = product('application')
        if (total) {
            ['lib/app.jar', 'lib/renderer.jar', 'lib/private.jar'].each { patchDeclaredSize(app, it, 48L * 1024 * 1024) }
        } else patchDeclaredSize(app, 'lib/private.jar', 64L * 1024 * 1024 + 1)

        when:
        resolve()

        then:
        thrown(IllegalArgumentException)
        !Files.exists(checkout.resolve('.schelm/prepared').resolve(digest(app)))
        !Files.exists(lock())
        !Files.exists(selectionIndex())

        where:
        total << [false, true]
    }

    def 'actual expansion is bounded even when the central directory understates member size'() {
        given:
        app = product('application', [:], ['lib/private.jar': new byte[64 * 1024 * 1024 + 1]])
        patchDeclaredSize(app, 'lib/private.jar', 1)

        when:
        resolve()

        then:
        thrown(IllegalArgumentException)
        !Files.exists(checkout.resolve('.schelm/prepared').resolve(digest(app)))
        !Files.exists(lock())
        !Files.exists(selectionIndex())
    }

    def 'oversized whole archives are rejected before opening or extracting them'() {
        given:
        app = temporary.resolve('too-large.zip')
        new RandomAccessFile(app.toFile(), 'rw').withCloseable { it.setLength(64L * 1024 * 1024 + 1) }

        when:
        resolve()

        then:
        thrown(IllegalArgumentException)
        !Files.exists(checkout.resolve('.schelm/prepared')) || Files.list(checkout.resolve('.schelm/prepared')).withCloseable { it.findAny().empty }
        !Files.exists(lock())
        !Files.exists(selectionIndex())
    }

    private static void patchDeclaredSize(Path archive, String name, long size) {
        byte[] bytes = Files.readAllBytes(archive)
        for (int offset = 0; offset + 46 < bytes.length; offset++) {
            if ((bytes[offset] & 255) != 0x50 || (bytes[offset + 1] & 255) != 0x4b ||
                (bytes[offset + 2] & 255) != 1 || (bytes[offset + 3] & 255) != 2) continue
            int length = (bytes[offset + 28] & 255) | ((bytes[offset + 29] & 255) << 8)
            if (new String(bytes, offset + 46, length, 'UTF-8') != name) continue
            for (int index = 0; index < 4; index++) bytes[offset + 24 + index] = (byte) (size >>> (index * 8))
            Files.write(archive, bytes)
            return
        }
        throw new AssertionError('Missing central-directory entry ' + name)
    }

    def 'escaping aliased and nonportable archive names are rejected: #path'() {
        given:
        app = product('application', [:], [(path): 'must not be extracted'.bytes])

        when:
        resolve()

        then:
        thrown(IllegalArgumentException)
        !Files.exists(lock())
        !Files.exists(selectionIndex())
        !Files.exists(temporary.resolve('escaped'))
        !Files.exists(checkout.resolve('.schelm/prepared/escaped'))

        where:
        path << ['../escaped', '/absolute', 'lib/../escaped', 'lib//alias.jar', './alias', 'lib/./alias.jar',
            'lib\\windows.jar', 'C:/drive.jar', 'metadata/NUL', 'metadata/trailing.', 'render/MAIN.render.groovy', 'render/Helpers.groovy/child']
    }

    def 'Package resolution retains the optional root license bytes'() {
        given:
        byte[] license = 'license text\n'.getBytes('UTF-8')
        app = product('application', [:], ['LICENSE': license])

        expect:
        Files.readAllBytes(resolve().application().product().directory().resolve('LICENSE')) == license
    }

    def 'only the exact root license member is admitted: #path'() {
        given:
        app = product('application', [:], [(path): 'not a supported license member'.bytes])

        when:
        resolve()

        then:
        thrown(IllegalArgumentException)

        where:
        path << ['license', 'LICENSE.txt', 'metadata/LICENSE', 'LICENSE/extra']
    }

    def 'case-aliased parent directories are rejected even when full member names differ'() {
        given:
        app = product('application', ['scripts.helpers': ['helpers/One.groovy', 'Helpers/Two.groovy']],
            ['render/Helpers.groovy': null, 'render/helpers/One.groovy': 'one'.bytes, 'render/Helpers/Two.groovy': 'two'.bytes])

        when:
        resolve()

        then:
        thrown(IllegalArgumentException)
        !Files.exists(lock())
        !Files.exists(selectionIndex())
    }

    def 'duplicate physical outer entries are rejected rather than selected by ZIP order'() {
        given:
        String alias = 'package.yamx'
        app = product('application', [:], [(alias): 'another descriptor'.bytes])
        String archive = new String(Files.readAllBytes(app), 'ISO-8859-1')
        Files.write(app, archive.replace(alias, 'package.yaml').getBytes('ISO-8859-1'))
        // Keep the container readable: this is a duplicate-name control, not ZIP corruption.
        new java.util.zip.ZipFile(app.toFile()).withCloseable { zip ->
            assert zip.entries().toList().count { it.name == 'package.yaml' } == 2
        }

        when:
        resolve()

        then:
        thrown(IllegalArgumentException)
        !Files.exists(lock())
        !Files.exists(selectionIndex())
    }

    def 'the selected central filename must belong to declared membership regardless of the local filename'() {
        given:
        app = product('application')
        byte[] bytes = Files.readAllBytes(app)
        String name = 'render/Helpers.groovy'
        for (int offset = 0; offset + 46 < bytes.length; offset++) {
            if ((bytes[offset] & 255) != 0x50 || (bytes[offset + 1] & 255) != 0x4b ||
                (bytes[offset + 2] & 255) != 1 || (bytes[offset + 3] & 255) != 2) continue
            int length = (bytes[offset + 28] & 255) | ((bytes[offset + 29] & 255) << 8)
            if (new String(bytes, offset + 46, length, 'UTF-8') == name) {
                System.arraycopy('render/Attacks.groovy'.bytes, 0, bytes, offset + 46, length)
                break
            }
        }
        Files.write(app, bytes)

        when:
        resolve()

        then:
        thrown(IllegalArgumentException)
        !Files.exists(lock())
        !Files.exists(selectionIndex())
    }

    def 'irrelevant local size and CRC fields cannot change centrally selected verified bytes'() {
        given:
        app = product('application')
        byte[] bytes = Files.readAllBytes(app)
        for (int offset = 0; offset + 46 < bytes.length; offset++) {
            if ((bytes[offset] & 255) != 0x50 || (bytes[offset + 1] & 255) != 0x4b ||
                (bytes[offset + 2] & 255) != 1 || (bytes[offset + 3] & 255) != 2) continue
            int length = (bytes[offset + 28] & 255) | ((bytes[offset + 29] & 255) << 8)
            if (new String(bytes, offset + 46, length, 'UTF-8') != 'lib/private.jar') continue
            int local = (bytes[offset + 42] & 255) | ((bytes[offset + 43] & 255) << 8) |
                ((bytes[offset + 44] & 255) << 16) | ((bytes[offset + 45] & 255) << 24)
            // Removing bit3 makes the still-zero local CRC/sizes authoritative, contradicting central metadata.
            bytes[offset + 8] = (byte) ((bytes[offset + 8] & 255) & ~8)
            bytes[local + 6] = (byte) ((bytes[local + 6] & 255) & ~8)
            break
        }
        Files.write(app, bytes)

        when:
        def selected = resolve()

        then:
        Files.readAllBytes(selected.application().product().directory().resolve('lib/private.jar')) == members('application')['lib/private.jar']
        Files.isRegularFile(selectionIndex())
        !Files.exists(lock())
    }

    def 'local-only names never select an extraction destination'() {
        given:
        byte[] bytes = Files.readAllBytes(app)
        int nameLength = (bytes[26] & 255) | ((bytes[27] & 255) << 8)
        assert new String(bytes, 30, nameLength, 'US-ASCII') == 'lib/app.jar'
        System.arraycopy('../evil.jar'.bytes, 0, bytes, 30, nameLength)
        Files.write(app, bytes)

        when:
        def selected = resolve()

        then:
        Files.readAllBytes(selected.application().product().directory().resolve('lib/app.jar')) == members('application')['lib/app.jar']
        !Files.exists(selected.application().product().directory().parent.resolve('evil.jar'))
        !Files.exists(temporary.resolve('evil.jar'))
    }

    def 'path-altering ZIP extra fields are rejected'() {
        given:
        app = temporary.resolve('unicode-extra.zip')
        new ZipOutputStream(Files.newOutputStream(app)).withCloseable { output ->
            def entry = new ZipEntry('package.yaml')
            // Info-ZIP Unicode Path extra field: no alternative path interpretation is accepted.
            entry.extra = [0x75, 0x70, 0, 0] as byte[]
            output.putNextEntry(entry)
            output.write("format: '1'\n".bytes)
            output.closeEntry()
        }

        when:
        resolve()

        then:
        thrown(IllegalArgumentException)
        !Files.exists(lock())
        !Files.exists(selectionIndex())
    }

    def 'ordinary inert metadata is delegated to the maintained ZIP reader'() {
        given:
        Map<String, byte[]> content = members('application')
        content['package.yaml'] = yaml(descriptor('application'))
        app = archive(content, ['render/Helpers.groovy': [0x34, 0x12, 2, 0, 7, 8] as byte[]])

        when:
        def selected = resolve()

        then:
        Files.readAllBytes(selected.application().product().directory().resolve('render/Helpers.groovy')) == content['render/Helpers.groovy']
    }

    def 'a valid Unicode-path extra field cannot supply an alternative member name'() {
        given:
        String name = 'render/Helpers.groovy'
        def field = new org.apache.commons.compress.archivers.zip.UnicodePathExtraField('render/Alternate.groovy', name.bytes)
        byte[] data = field.localFileDataData
        byte[] extra = new byte[data.length + 4]
        extra[0] = 0x75; extra[1] = 0x70; extra[2] = (byte)data.length; extra[3] = (byte)(data.length >>> 8)
        System.arraycopy(data, 0, extra, 4, data.length)
        Map<String, byte[]> content = members('application')
        content['package.yaml'] = yaml(descriptor('application'))
        app = archive(content, [(name): extra])

        when:
        resolve()

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message.contains('Unsupported path/ZIP64 extra field')
        !Files.exists(lock())
        !Files.exists(selectionIndex())
        !Files.exists(checkout.resolve('.schelm/prepared').resolve(digest(app)))
    }

    def 'outer archive symlink and nonregular entries are rejected: #attributes on #platform'() {
        given:
        app = product('application')
        markEntryAttributes(app, 'lib/private.jar', attributes, platform)

        when:
        resolve()

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message.contains('Links/nonregular')
        !Files.exists(lock())
        !Files.exists(selectionIndex())

        where:
        attributes        | platform
        (0120777 << 16)    | 3
        (0120777 << 16)    | 0
        (0010644 << 16)    | 0
        (0040755 << 16)    | 0
        0x10              | 0
        8                 | 0
        (0010644 << 16)    | 3
        (0140644 << 16)    | 3
        0x400             | 0
        0x40              | 0
    }

    /** Patch standard ZIP central-directory type bits; ZipOutputStream itself only writes regular files. */
    private static void markEntryAttributes(Path archive, String name, int attributes, int platform) {
        byte[] bytes = Files.readAllBytes(archive)
        for (int offset = 0; offset + 46 < bytes.length; offset++) {
            if ((bytes[offset] & 255) != 0x50 || (bytes[offset + 1] & 255) != 0x4b ||
                (bytes[offset + 2] & 255) != 1 || (bytes[offset + 3] & 255) != 2) continue
            int length = (bytes[offset + 28] & 255) | ((bytes[offset + 29] & 255) << 8)
            if (new String(bytes, offset + 46, length, 'UTF-8') != name) continue
            bytes[offset + 5] = (byte) platform
            for (int index = 0; index < 4; index++) bytes[offset + 38 + index] = (byte) (attributes >>> (index * 8))
            Files.write(archive, bytes)
            return
        }
        throw new AssertionError('Missing central-directory entry ' + name)
    }

    def 'understated ordinary footer counts cannot bypass the actual entry limit'() {
        given:
        Map<String, byte[]> extra = [:]
        (0..4096).each { extra["metadata/extra-${it}.txt".toString()] = new byte[0] }
        app = product('application', [:], extra)
        byte[] bytes = Files.readAllBytes(app)
        int end = bytes.length - 22
        bytes[end + 8] = 1; bytes[end + 9] = 0
        bytes[end + 10] = 1; bytes[end + 11] = 0
        Files.write(app, bytes)

        when:
        resolve()

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message.contains('Excessive ZIP entries')
        !Files.exists(lock())
        !Files.exists(selectionIndex())
        !Files.exists(checkout.resolve('.schelm/prepared').resolve(digest(app)))
    }

    def 'forged tiny ZIP64 counts are rejected before opening an eager #container reader'() {
        given:
        if (container == 'outer') Files.write(app, zip64Count(Files.readAllBytes(app)))
        else app = product('application', [:], ['lib/private.jar': zip64Count(members('application')['lib/private.jar'])])

        when:
        def result = boundedPreparation('ZIP64/multidisk')

        then:
        result.exit == 0
        result.output.contains('Rejected malformed archive before unbounded allocation')
        !result.output.contains('OutOfMemoryError')
        !Files.exists(lock())
        !Files.exists(selectionIndex())
        !Files.exists(checkout.resolve('.schelm/prepared').resolve(digest(app)))

        where:
        container << ['outer', 'inner']
    }

    def 'portable path metadata is bounded before ancestor expansion: #shape'() {
        given:
        app = product('application', [:], [(path): new byte[0]])

        when:
        def result = boundedPreparation('Excessive archive path length/depth')

        then:
        result.exit == 0
        result.output.contains('Rejected malformed archive before unbounded allocation')
        !Files.exists(lock())
        !Files.exists(selectionIndex())
        !Files.exists(checkout.resolve('.schelm/prepared').resolve(digest(app)))

        where:
        shape             | path
        'long component'  | ('x' * 1025) + '.txt'
        'deep path'       | ('a/' * 33) + 'x.txt'
        'maximum ZIP name'| ('a/' * 32760) + 'x.txt'
    }

    private Map boundedPreparation(String reason) {
        Process process = new ProcessBuilder(Path.of(System.getProperty('java.home'), 'bin/java').toString(),
            '-Xmx32m', '-cp', System.getProperty('schelm.test.classpath'), ArchivePreparationProbe.name,
            checkout.toString(), app.toString(), ops.toString(), reason).redirectErrorStream(true).start()
        boolean finished
        try { finished = process.waitFor(20, java.util.concurrent.TimeUnit.SECONDS) }
        finally { if (process.isAlive()) process.destroyForcibly() }
        String output = process.inputStream.getText('UTF-8')
        assert finished : output
        [exit: process.exitValue(), output: output]
    }

    // The small input can drive an enormous JDK constructor allocation without the footer guard.
    private static byte[] zip64Count(byte[] original) {
        int end = original.length - 22
        def result = new ByteArrayOutputStream()
        result.write(original, 0, end)
        def footer = java.nio.ByteBuffer.allocate(76).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        long size = (original[end + 12] & 255) | ((original[end + 13] & 255) << 8) |
            ((original[end + 14] & 255) << 16) | ((original[end + 15] & 255) << 24)
        long offset = (original[end + 16] & 255) | ((original[end + 17] & 255) << 8) |
            ((original[end + 18] & 255) << 16) | ((original[end + 19] & 255) << 24)
        footer.putInt(0x06064b50).putLong(44).putShort((short)45).putShort((short)45).putInt(0).putInt(0)
            .putLong(16777216).putLong(16777216).putLong(size).putLong(offset)
            .putInt(0x07064b50).putInt(0).putLong(end).putInt(1)
        result.write(footer.array())
        byte[] ordinary = Arrays.copyOfRange(original, end, original.length)
        [8, 9, 10, 11].each { ordinary[it] = (byte)255 }
        result.write(ordinary)
        result.toByteArray()
    }

    def 'corrupt CRC metadata cannot qualify actual #container bytes'() {
        given:
        if (container == 'outer') corruptCentral(app, 'lib/private.jar', 16, 0)
        else {
            Path inner = temporary.resolve('bad-crc.jar')
            Files.write(inner, jar(['private/marker.txt': 'nonzero CRC'.bytes]))
            corruptCentral(inner, 'private/marker.txt', 16, 0)
            app = product('application', [:], ['lib/private.jar': Files.readAllBytes(inner)])
        }

        when:
        resolve()

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message.contains('size/CRC differs')
        !Files.exists(lock())
        !Files.exists(selectionIndex())
        !Files.exists(checkout.resolve('.schelm/prepared').resolve(digest(app)))

        where:
        container << ['outer', 'inner']
    }

    def 'unsupported outer encryption and methods are rejected before preparation: #field=#value'() {
        given:
        corruptCentral(app, 'lib/private.jar', field, value)

        when:
        resolve()

        then:
        thrown(IllegalArgumentException)
        !Files.exists(lock())
        !Files.exists(selectionIndex())
        !Files.exists(checkout.resolve('.schelm/prepared').resolve(digest(app)))

        where:
        field | value
        8     | 1
        10    | 12
    }

    private static void corruptCentral(Path archive, String name, int field, long value) {
        byte[] bytes = Files.readAllBytes(archive)
        for (int offset = 0; offset + 46 < bytes.length; offset++) {
            if ((bytes[offset] & 255) != 0x50 || (bytes[offset + 1] & 255) != 0x4b ||
                (bytes[offset + 2] & 255) != 1 || (bytes[offset + 3] & 255) != 2) continue
            int length = (bytes[offset + 28] & 255) | ((bytes[offset + 29] & 255) << 8)
            if (new String(bytes, offset + 46, length, 'UTF-8') != name) continue
            int width = field == 8 || field == 10 ? 2 : 4
            for (int i = 0; i < width; i++) bytes[offset + field + i] = (byte)(value >>> (8 * i))
            Files.write(archive, bytes)
            return
        }
        throw new AssertionError('Missing central entry ' + name)
    }

    def 'the selected pair shares an inner expansion budget even when each product and JAR fits'() {
        given:
        byte[] zeros = new byte[48 * 1024 * 1024]
        byte[] one = jar(['one/a.txt': zeros, 'one/b.txt': zeros])
        byte[] two = jar(['two/a.txt': zeros, 'two/b.txt': zeros])
        byte[] three = jar(['three/a.txt': zeros, 'three/b.txt': zeros])
        app = product('application', [jars: ['lib/app.jar', 'lib/renderer.jar', 'lib/private.jar', 'lib/second.jar']],
            ['lib/private.jar': one, 'lib/second.jar': two])
        ops = product('operations', [jars: ['lib/ops.jar', 'lib/third.jar']], ['lib/third.jar': three])

        when:
        resolve()

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message.contains('combined inner JAR expansion')
        !Files.exists(lock())
        !Files.exists(selectionIndex())
        !Files.exists(checkout.resolve('.schelm/prepared').resolve(digest(ops)))
    }

    def 'the selected pair shares an inner entry budget across ordinary small JARs'() {
        given:
        app = product('application', [jars: ['lib/app.jar', 'lib/renderer.jar', 'lib/private.jar', 'lib/second.jar']],
            ['lib/private.jar': resourceJar('one'), 'lib/second.jar': resourceJar('two')])
        ops = product('operations', [jars: ['lib/ops.jar', 'lib/third.jar']], ['lib/third.jar': resourceJar('three')])

        when:
        resolve()

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message.contains('combined inner JAR entries')
        !Files.exists(lock())
        !Files.exists(selectionIndex())
        !Files.exists(checkout.resolve('.schelm/prepared').resolve(digest(ops)))
    }

    def 'a shared Operator pairs with three Applications above the single-pair budget and a fourth hits the release limit'() {
        given:
        ops = finishedOperator()
        byte[] firstLibrary = resourceJar('primary', 13000)
        byte[] secondLibrary = resourceJar('secondary', 13000)
        def wide = { String id ->
            Path original = finishedApplication(id, [
                jars: ['lib/app.jar', 'lib/renderer.jar', 'lib/private.jar', 'lib/second.jar']],
                ['lib/private.jar': firstLibrary, 'lib/second.jar': secondLibrary])
            application(original.toString(), id)
        }
        def checks = []
        def operator = operatorPin()
        def members = ['api', 'sync', 'worker'].collectEntries { name ->
            [(name): releaseMember(wide(name), operator, { checks << it } as PackageResolver.OperationsCheck)]
        }
        admit('test', REQUIRED, null, operator, WRITE_LOCK)

        when:
        def release = group(members, WRITE_LOCK, REQUIRED)
        byte[] reviewed = Files.readAllBytes(groupLock())
        byte[] reviewedOperator = Files.readAllBytes(operator.path())

        then:
        release.members().keySet() == members.keySet()
        checks.size() == 3
        checks.every { it.is(checks.first()) }
        release.members().values().every { it.pair().operations().product().is(checks.first()) }

        when:
        group(members + [fourth: releaseMember(wide('fourth'), operator)], WRITE_LOCK, REQUIRED)

        then:
        def rejected = thrown(PackageVerificationException)
        rejected.message.contains('member fourth')
        rejected.cause.message.contains('combined inner JAR entries')
        rejected.cause.message.contains('release /')
        Files.readAllBytes(groupLock()) == reviewed
        Files.readAllBytes(operator.path()) == reviewedOperator
        !Files.exists(selectionIndex())
    }

    def 'late sibling #problem fails its own pair and leaves an established optional selection index alone'() {
        given:
        app = finishedApplication('sample-app')
        ops = finishedOperator()
        group([api: releaseMember(application())])
        byte[] prior = Files.readAllBytes(selectionIndex())
        def missingContract = [requiresContracts: [records: [
            artifact: 'example:shared:1.0', types: ['example.Ops'], sha256: 'a' * 64
        ]]]
        Map changes = problem == 'contract' ? missingContract : [:]
        if (problem == 'root type') changes = ['roots.application.type': 'inspection.application.OrderView']
        Map extras = switch (problem) {
            case 'class' -> ['lib/private.jar': jar(['inspection/operator/Stage.class': [0, 1] as byte[]])]
            case 'owner' -> ['lib/app.jar': jar(['example/WrongOwner.class': [0, 1] as byte[]])]
            case 'factory' -> ['lib/app.jar': jar(compiledClasses('application').findAll { name, bytes ->
                !name.endsWith('Orders_DSL$Builder.class')
            })]
            default -> [:]
        }
        Path sibling = finishedApplication('sync', changes, extras)
        Path newApp = finishedApplication('new-api')

        when:
        group([api: releaseMember(application(newApp.toString(), 'new-api')),
               sync: releaseMember(application(sibling.toString(), problem == 'identity' ? 'wrong' : 'sync'))])

        then:
        def rejected = thrown(PackageVerificationException)
        rejected.message.contains('member sync')
        failureChain(rejected).any { it.message?.toLowerCase(Locale.ROOT)?.contains(reason) }
        Files.readAllBytes(selectionIndex()) == prior
        !Files.exists(groupLock())

        where:
        problem    | reason
        'contract' | 'does not offer records'
        'class'    | 'colliding class inspection/operator/stage.class'
        'owner'    | 'applicationtype in its declared applicationjar'
        'factory'  | 'cannot link original package roots'
        'root type' | 'cannot link original package roots'
        'identity' | 'expected wrong:1.0, found application sync:1.0'
    }

    def 'the group writer rechecks reviewed files and releases ownership on #change'() {
        given:
        app = finishedApplication('sample-app')
        ops = finishedOperator()
        def operator = operatorPin()
        admit('test', REQUIRED, null, operator, WRITE_LOCK)
        def original = [api: releaseMember(application(), operator)]
        group(original, WRITE_LOCK, REQUIRED)
        String reviewed = Files.readString(groupLock())
        String reviewedOperator = Files.readString(operator.path())
        def guard = {
            switch (change) {
                case 'release lock' -> Files.writeString(groupLock(), '# concurrent review\n', java.nio.file.StandardOpenOption.APPEND)
                case 'Operations lock' -> Files.writeString(operator.path(), '# concurrent review\n', java.nio.file.StandardOpenOption.APPEND)
                case 'interrupt' -> Thread.currentThread().interrupt()
                case 'second writer' -> group(original, WRITE_LOCK, REQUIRED)
            }
        } as PackageResolver.BeforeLockWrite

        when:
        Throwable rejected
        try {
            group(original + [renamed: releaseMember(application(), operator)], WRITE_LOCK, REQUIRED, guard)
        } catch (PackageVerificationException | java.util.concurrent.CancellationException failure) {
            rejected = failure
        } finally {
            Thread.interrupted()
        }

        then:
        rejected?.message?.contains(reason)
        Files.readString(groupLock()) == (change == 'release lock' ? reviewed + '# concurrent review\n' : reviewed)
        Files.readString(operator.path()) == (change == 'Operations lock' ? reviewedOperator + '# concurrent review\n' : reviewedOperator)
        !Files.exists(selectionIndex())
        group(original, WRITE_LOCK, REQUIRED).members().keySet() == ['api'] as Set

        where:
        change          | reason
        'release lock'  | 'Lock changed'
        'Operations lock' | 'Lock changed'
        'interrupt'     | 'interrupted'
        'second writer' | 'Another resolve'
    }

    private static byte[] resourceJar(String prefix, int count = 12000) {
        Map<String, byte[]> resources = [:]
        (1..count).each { resources["$prefix/resource-$it".toString()] = new byte[0] }
        jar(resources)
    }

    private Path finishedApplication(String id, Map changes = [:], Map extras = [:]) {
        product('application', [id: id, 'roots.application.type': 'inspection.application.Orders'] + changes,
            ['lib/app.jar': jar(compiledClasses('application'))] + extras)
    }

    private Path finishedOperator() {
        product('operations', ['roots.environment.type': 'inspection.operator.Stage'],
            ['lib/ops.jar': jar(compiledClasses('operator') + compiledClasses('contract'))])
    }

    private static Map<String, byte[]> compiledClasses(String component) {
        Path classes = Path.of(System.getProperty('schelm.inspection.fixtures'))
        Map<String, byte[]> result = [:]
        Files.walk(classes.resolve('inspection').resolve(component)).withCloseable { paths ->
            paths.filter(Files::isRegularFile).sorted().forEach { path ->
                result[classes.relativize(path).toString()] = Files.readAllBytes(path)
            }
        }
        result
    }

    private Path groupLock() { checkout.resolve('locks/test/releases/records.lock') }

    private PackageResolver.MemberSelection releaseMember(PackageResolver.Selection selection,
            PackageResolver.PackagePin operator = operatorPin(), PackageResolver.OperationsCheck check = null) {
        new PackageResolver.MemberSelection(selection, operator, check)
    }

    private PackageResolver.ReleaseAdmission group(Map<String, PackageResolver.MemberSelection> members,
            PackageResolver.AdmissionAction action = RESOLVE, PackageResolver.LockPolicy policy = OPTIONAL,
            PackageResolver.BeforeLockWrite guard = { } as PackageResolver.BeforeLockWrite) {
        PackageResolver.admitRelease(checkout, 'test', policy, 'records', '1.0', null, groupLock(), members, action, null, guard)
    }

    def 'Package cannot select or embed executable logging infrastructure: #resource'() {
        given:
        app = product('application', [:], ['lib/private.jar': jar([(resource): 'SECRET_PROVIDER_SENTINEL'.bytes])])

        when:
        resolve()

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message.contains('Executable owns logging')
        !Files.exists(lock())
        !Files.exists(selectionIndex())
        !Files.exists(checkout.resolve('.schelm/prepared').resolve(digest(app)))

        where:
        resource << ['META-INF/services/org.slf4j.spi.SLF4JServiceProvider',
                     'META-INF/services/ch.qos.logback.classic.spi.Configurator',
                     'META-INF/services/org.jboss.logging.LoggerProvider',
                     'org/slf4j/impl/StaticLoggerBinder.class', 'ch/qos/logback/classic/Logger.class',
                     'org/slf4j/simple/SimpleLogger.class', 'org/slf4j/jul/JDK14LoggerFactory.class',
                     'org/slf4j/bridge/SLF4JBridgeHandler.class', 'org/apache/logging/log4j/core/Logger.class']
    }

    def 'unsupported or credential-bearing locators fail before retrieval: #location'() {
        when:
        resolveSelection(application(location), operator())

        then:
        def failure = thrown(IllegalArgumentException)
        !failureChain(failure).any { it.message?.contains('SECRET_') }
        !Files.exists(lock())
        !Files.exists(selectionIndex())
        !Files.exists(checkout.resolve('.schelm'))

        where:
        location << ['ftp://example.org/app.zip', 'http://user:password@example.org/app.zip', 'https://example.org/app.zip?token=secret',
            'https://example.org/app.zip#part', 'file://host/app.zip', 'http:opaque', 'maven:org.example:app:2.0', 'maven:org.example:app:1.0',
            'http://user:SECRET_PASSWORD@example.org/app.zip', 'https://example.org/app.zip?token=SECRET_TOKEN',
            'maven:SECRET_USERNAME:SECRET_PASSWORD:app:1.0']
    }
    private static List<Throwable> failureChain(Throwable failure) {
        def failures = []
        for (Throwable current = failure; current != null && failures.size() < 12; current = current.cause) failures << current
        failures
    }

}
