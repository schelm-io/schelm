// SPDX-License-Identifier: Apache-2.0
package io.schelm.distribution

import spock.lang.Specification
import spock.lang.TempDir
import java.nio.file.*
import java.nio.file.attribute.PosixFilePermissions
import java.util.function.Function

class RepositoryAuthenticationSpec extends Specification {
    @TempDir Path directory
    List<String> reads = []
    Function<String, String> environment = { name -> reads << name; [USER: ' user ', PASS: 'p:a ss '][name] }

    def 'one scope admits only the HTTPS host effective port and complete path segment'() {
        given:
        def binding = binding('https://REPO.example.invalid/repository/schelm/')

        expect:
        binding.admits(URI.create(target)) == admitted
        reads.empty

        where:
        target                                                                  | admitted
        'https://repo.example.invalid/repository/schelm/app/1/app-1.zip'           | true
        'https://repo.EXAMPLE.invalid:443/repository/schelm/ops.zip'               | true
        'https://repo.example.invalid/repository/schelm'                           | false
        'https://repo.example.invalid/repository/schelm/'                          | false
        'https://repo.example.invalid/repository/schelm-extra/app.zip'             | false
        'https://repo.example.invalid/repository/sibling/app.zip'                  | false
        'https://other.example.invalid/repository/schelm/app.zip'                  | false
        'https://repo.example.invalid:444/repository/schelm/app.zip'               | false
        'http://repo.example.invalid/repository/schelm/app.zip'                    | false
        'file:///tmp/product.zip'                                                 | false
    }

    def 'explicit root scope admits descendants while retaining origin and effective port restrictions'() {
        given:
        def auth = binding('https://repo.invalid/')

        expect:
        auth.admits(URI.create('https://REPO.invalid:443/artifact.zip'))
        !auth.admits(URI.create('https://repo.invalid/'))
        !auth.admits(URI.create('https://repo.invalid:444/artifact.zip'))
        !auth.admits(URI.create('https://other.invalid/artifact.zip'))
        reads.empty
    }

    def 'ambiguous scope and selected artifact forms fail before normalization: #path'() {
        when:
        binding('https://repo.example.invalid' + path)

        then:
        def failure = thrown(CredentialFailure)
        failure.kind() == CredentialFailure.Kind.CONFIGURATION
        reads.empty

        when:
        binding('https://repo.example.invalid/repository/schelm/').admits(URI.create('https://repo.example.invalid' + path))

        then:
        thrown(IllegalArgumentException)
        reads.empty

        where:
        path << ['/repository/schelm/../sibling/app', '/repository/./schelm/app', '/repository//schelm/app',
                 '/repository/schelm/%2e%2e/app', '/repository/schelm%2fapp', '/repository/schelm/%252fapp',
                 '/repository/schelm/app;param', '/repository/schelm/app?q=1', '/repository/schelm/app#part']
    }

    def 'invalid metadata is rejected without inspecting named values'() {
        when:
        RepositoryAuthentication.binding(scope, userEnv, userFile, passEnv, passFile, environment)

        then:
        def failure = thrown(CredentialFailure)
        failure.kind() == CredentialFailure.Kind.CONFIGURATION
        reads.empty

        where:
        scope                             | userEnv | userFile    | passEnv | passFile
        null                              | 'USER'  | null        | 'PASS'  | null
        'http://repo.invalid/r/'           | 'USER'  | null        | 'PASS'  | null
        'https://u:p@repo.invalid/r/'      | 'USER'  | null        | 'PASS'  | null
        'https://repo.invalid:/r/'         | 'USER'  | null        | 'PASS'  | null
        'https://[fe80::1%en0]/r/'         | 'USER'  | null        | 'PASS'  | null
        'https://[fe80::1%25en0]/r/'       | 'USER'  | null        | 'PASS'  | null
        'https://repo.invalid:0/r/'        | 'USER'  | null        | 'PASS'  | null
        'https://repo.invalid:65536/r/'    | 'USER'  | null        | 'PASS'  | null
        'https://repo.invalid/r'           | 'USER'  | null        | 'PASS'  | null
        'https://repo.invalid./r/'         | 'USER'  | null        | 'PASS'  | null
        'https://repo.invalid/r/'          | null    | null        | 'PASS'  | null
        'https://repo.invalid/r/'          | 'USER'  | null        | null    | null
        'https://repo.invalid/r/'          | 'USER'  | 'user.txt'  | 'PASS'  | null
        'https://repo.invalid/r/'          | 'USER'  | null        | 'PASS'  | 'pass.txt'
        'https://repo.invalid/r/'          | ''      | null        | 'PASS'  | null
        'https://repo.invalid/r/'          | 'op://x'| null        | 'PASS'  | null
        'https://repo.invalid/r/'          | null    | 'op://x'    | 'PASS'  | null
    }

    def 'anonymous has no binding and zero selected matches rejects before reads or cache creation'() {
        expect:
        RepositoryAuthentication.binding(null, null, null, null, null, environment) == null

        when:
        admit('https://other.invalid/r/app.zip', null, binding('https://repo.invalid/r/'))

        then:
        def failure = thrown(CredentialFailure)
        failure.kind() == CredentialFailure.Kind.CONFIGURATION
        reads.empty
        !Files.exists(directory.resolve('.schelm'))
    }

    def 'Maven repository evidence is checked before expansion can erase dot segments'() {
        when:
        admit('maven:group:app:1', 'https://repo.invalid/r/../r/', binding('https://repo.invalid/r/'))

        then:
        def failure = thrown(CredentialFailure)
        failure.kind() == CredentialFailure.Kind.CONFIGURATION
        reads.empty
    }

    def 'all env and file combinations produce identical exact Basic bytes without trimming'() {
        given:
        Path user = directory.resolve('username')
        Path pass = directory.resolve('password')
        Files.writeString(user, ' user \r\n')
        Files.writeString(pass, 'p:a ss \n')
        def binding = RepositoryAuthentication.binding('https://repo.invalid/r/', userFile ? null : 'USER', userFile ? user.toString() : null,
                passFile ? null : 'PASS', passFile ? pass.toString() : null, environment)

        expect:
        reads.empty
        binding.authorization() == 'Basic ' + Base64.encoder.encodeToString(' user :p:a ss '.getBytes('US-ASCII'))
        reads == ([userFile ? null : 'USER', passFile ? null : 'PASS'].findAll())
        !binding.toString().contains(' user ')

        where:
        [userFile, passFile] << [[false, true], [false, true]].combinations()
    }

    def 'strict component policy rejects #description in env and files'() {
        given:
        Path input = directory.resolve('input')
        Files.write(input, bytes)
        def fileBinding = RepositoryAuthentication.binding('https://repo.invalid/r/', null, input.toString(), 'PASS', null, environment)

        when:
        fileBinding.authorization()

        then:
        def failure = thrown(CredentialFailure)
        failure.kind() == CredentialFailure.Kind.INPUT

        where:
        description         | bytes
        'empty'             | new byte[0]
        'only newline'      | '\n'.bytes
        'double newline'    | 'user\n\n'.bytes
        'lone CR'           | 'user\r'.bytes
        'embedded newline'  | 'us\ner'.bytes
        'colon username'    | 'user:name'.bytes
        'control'           | [117, 0, 115] as byte[]
        'DEL'               | [117, 127, 115] as byte[]
        'UTF8 non-ASCII'    | 'usér'.getBytes('UTF-8')
        'UTF8 BOM'          | '\uFEFFuser'.getBytes('UTF-8')
        'malformed UTF8'    | [0xc3, 0x28] as byte[]
        'oversized'         | ('x' * (RepositoryAuthentication.MAX_COMPONENT_BYTES + 1)).bytes
    }

    def 'named env input rejects missing empty controls colon username and non-ASCII'() {
        given:
        def binding = RepositoryAuthentication.binding('https://repo.invalid/r/', 'USER', null, 'PASS', null,
                { name -> name == 'USER' ? value : 'password' } as Function)

        when:
        binding.authorization()

        then:
        def failure = thrown(CredentialFailure)
        failure.kind() == CredentialFailure.Kind.INPUT

        where:
        value << [null, '', 'us:er', 'user\n', 'us\ter', 'usér', 'x' * (RepositoryAuthentication.MAX_COMPONENT_BYTES + 1)]
    }

    def 'password negatives apply the same strict policy without rejecting valid password colons'() {
        given:
        Path input = directory.resolve('password')
        Files.write(input, value == null ? new byte[0] : value.getBytes('UTF-8'))
        def binding = RepositoryAuthentication.binding('https://repo.invalid/r/', 'USER', null,
                fromFile ? null : 'PASS', fromFile ? input.toString() : null,
                { name -> name == 'USER' ? 'user' : value } as Function)

        when:
        binding.authorization()

        then:
        def failure = thrown(CredentialFailure)
        failure.kind() == CredentialFailure.Kind.INPUT

        where:
        [fromFile, value] << [[false, true], [null, '', 'p\nword', 'pass\r', 'p\u0000word', 'páss', '\uFEFFpass', 'x' * (RepositoryAuthentication.MAX_COMPONENT_BYTES + 1)]].combinations()
    }

    def 'exact maximum content size is admitted and the optional file ending counts toward the byte cap'() {
        given:
        Path input = directory.resolve('password')
        Files.writeString(input, 'x' * RepositoryAuthentication.MAX_COMPONENT_BYTES)
        def binding = RepositoryAuthentication.binding('https://repo.invalid/r/', 'USER', null, null, input.toString(), environment)

        expect:
        binding.authorization().startsWith('Basic ')

        when:
        Files.writeString(input, 'x' * RepositoryAuthentication.MAX_COMPONENT_BYTES + '\n')
        binding.authorization()

        then:
        thrown(CredentialFailure)
    }

    def 'temporary cleanup preserves the primary credential graph and existing suppressed identities'() {
        given:
        Path nonempty = Files.createDirectory(directory.resolve('nonempty'))
        Files.writeString(nonempty.resolve('member'), 'kept')
        def original = new IOException('original transport failure')
        def alreadySuppressed = new IllegalStateException('original suppressed object')
        original.addSuppressed(alreadySuppressed)
        def marker = new CredentialFailure(CredentialFailure.Kind.TRANSFER, original)

        when:
        PackageResolver.deleteTemporary(nonempty, marker)

        then:
        marker.cause.is(original)
        original.suppressed[0].is(alreadySuppressed)
        marker.suppressed.length == 1
        marker.suppressed[0] instanceof DirectoryNotEmptyException
        Files.readString(nonempty.resolve('member')) == 'kept'
    }

    def 'cleanup-only IO remains the original local failure'() {
        given:
        Path nonempty = Files.createDirectory(directory.resolve('nonempty'))
        Files.writeString(nonempty.resolve('member'), 'kept')

        when:
        PackageResolver.deleteTemporary(nonempty, null)

        then:
        thrown(DirectoryNotEmptyException)
    }

    def 'already interrupted retrieval reads no credentials and retains the cancellation fact'() {
        given:
        def auth = binding('https://repo.invalid/r/')
        Thread.currentThread().interrupt()

        when:
        auth.authorization()

        then:
        def failure = thrown(CredentialFailure)
        failure.cause instanceof java.util.concurrent.CancellationException
        Thread.currentThread().isInterrupted()
        reads.empty

        cleanup:
        Thread.interrupted()
    }

    def 'files must be readable real regular files and reads remain bounded'() {
        given:
        Path input = directory.resolve('input')
        Path target = directory.resolve('target')
        Files.writeString(target, 'user')
        switch (kind) {
            case 'symlink': Files.createSymbolicLink(input, target); break
            case 'directory': Files.createDirectory(input); break
            case 'unreadable': Files.writeString(input, 'user'); Files.setPosixFilePermissions(input, [] as Set); break
            case 'oversized': Files.writeString(input, 'x' * (RepositoryAuthentication.MAX_COMPONENT_BYTES + 1)); break
        }
        def binding = RepositoryAuthentication.binding('https://repo.invalid/r/', null, input.toString(), 'PASS', null, environment)

        when:
        binding.authorization()

        then:
        def failure = thrown(CredentialFailure)
        failure.kind() == CredentialFailure.Kind.INPUT

        cleanup:
        if (kind == 'unreadable') Files.setPosixFilePermissions(input, PosixFilePermissions.fromString('rw-------'))

        where:
        kind << ['missing', 'symlink', 'directory', 'unreadable', 'oversized']
    }

    private RepositoryAuthentication binding(String scope) {
        RepositoryAuthentication.binding(scope, 'USER', null, 'PASS', null, environment)
    }
    private void admit(String application, String repository, RepositoryAuthentication authentication) {
        def app = new PackageResolver.PackagePin(new PackageResolver.Selection('app', '1', application), repository,
            directory.resolve('locks/test/deployments/orders.lock'), 'orders', null)
        def ops = new PackageResolver.PackagePin(new PackageResolver.Selection('ops', '1', 'local.zip'), null,
            directory.resolve('locks/test/operations/platform.lock'), 'platform', 'default')
        PackageResolver.admit(directory, 'test', PackageResolver.LockPolicy.OPTIONAL, app, ops,
            PackageResolver.AdmissionAction.RESOLVE, authentication, null)
    }

}
