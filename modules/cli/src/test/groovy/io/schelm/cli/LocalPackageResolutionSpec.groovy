// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli

import io.schelm.distribution.ProductArchive
import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import spock.lang.Shared
import spock.lang.Specification
import spock.lang.TempDir

import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** Real producer ZIPs and separate CLI JVMs: source freshness is distinct from pinned replay. */
class LocalPackageResolutionSpec extends Specification {
    @Shared @TempDir File baseline
    @TempDir File directory
    File checkout

    def setupSpec() {
        File fixture = new File(System.getProperty('schelm.cli.fixtures'), 'order')
        copyTree(new File(fixture, 'models'), new File(baseline, 'models'))
        copyTree(new File(fixture, 'packages'), new File(baseline, 'packages'))
        ResolvedFixture.copyConfig(fixture.toPath(), baseline.toPath())
        assert invoke(baseline, 'resolve', ['--operations', 'default', '--write-lock']).exit == 0
        def resolved = invoke(baseline, 'resolve', ['--write-lock'])
        assert resolved.exit == 0 : resolved.stderr
    }

    def setup() {
        checkout = new File(directory, 'checkout')
        copyTree(baseline, checkout)
    }

    def 'a non-directory cache area is OUTPUT failure before Model evaluation or publication'() {
        given:
        new File(checkout, '.schelm').deleteDir()
        new File(checkout, '.schelm').text = 'retain this local file'
        byte[] reviewed = lock().bytes
        File output = new File(directory, 'output')
        output.mkdir()
        new File(output, 'old').text = 'complete old output'

        when:
        def result = invoke(checkout, 'render', ['-s', 'test', '-o', output.absolutePath])

        then:
        result.exit == 11
        result.stdout.empty
        result.stderr.contains('[LOCK]')
        lock().bytes == reviewed
        new File(checkout, '.schelm').text == 'retain this local file'
        new File(output, 'old').text == 'complete old output'
        !new File(directory, '.output.schelm-backup').exists()
        !new File(directory, '.output.schelm-staging').exists()
    }

    def 'unreadable #role returns INPUT without changing reviewed state or previous output'() {
        given:
        if (role == 'render inputs') {
            new File(checkout, 'unreadable').mkdir()
            new File(checkout, 'schelm.yaml').append('  inputs: unreadable\n')
        }
        File input = role == 'render inputs' ? new File(checkout, 'unreadable')
                : role == 'descriptor' ? new File(checkout, 'schelm.yaml')
                : role == 'Package' ? product('application')
                : new File(checkout, 'models/application.acme-order-application.yaml')
        def permissions = Files.getPosixFilePermissions(input.toPath())
        byte[] reviewed = lock().bytes
        File output = new File(directory, 'output')
        output.mkdir()
        new File(output, 'old').text = 'complete old output'
        Files.setPosixFilePermissions(input.toPath(), [] as Set)

        when:
        def result = role == 'Package' ? invoke(checkout, 'resolve')
                : invoke(checkout, 'render', ['-s', 'test', '-o', output.absolutePath])

        then:
        result.exit == 4
        result.stdout.empty
        !result.stderr.empty
        lock().bytes == reviewed
        new File(output, 'old').text == 'complete old output'
        !new File(directory, '.output.schelm-backup').exists()
        !new File(directory, '.output.schelm-staging').exists()

        cleanup:
        if (input.exists()) Files.setPosixFilePermissions(input.toPath(), permissions)

        where:
        role << ['descriptor', 'Package', 'Model', 'render inputs']
    }

    def 'a missing declared Model source is INPUT before evaluation and preserves complete output'() {
        given:
        assert new File(checkout, 'models/application.acme-order-application.yaml').delete()
        byte[] reviewed = lock().bytes
        File output = new File(directory, 'output')
        output.mkdir()
        new File(output, 'old').text = 'complete old output'

        when:
        def result = invoke(checkout, 'render', ['-s', 'test', '-o', output.absolutePath])

        then:
        result.exit == 4
        result.stdout.empty
        result.stderr.contains('[MODEL_SOURCES]')
        lock().bytes == reviewed
        new File(output, 'old').text == 'complete old output'
        !new File(directory, '.output.schelm-backup').exists()
    }

    def 'authored Model #type.name is MODEL rather than inferred INPUT at #flags'() {
        given:
        File descriptor = new File(checkout, 'schelm.yaml')
        descriptor.text = descriptor.text.replaceAll('application: models/[^\n]+', 'application: models/authored.groovy')
        new File(checkout, 'models/authored.groovy').text = "throw new ${type.name}('SECRET_AUTHORED_IO')\n"
        byte[] reviewed = lock().bytes
        File output = new File(directory, 'output')
        output.mkdir()
        new File(output, 'old').text = 'complete old output'

        when:
        def result = invoke(checkout, 'render', ['-s', 'test', '-o', output.absolutePath] + flags)

        then:
        result.exit == 5
        result.stdout.empty
        result.stderr.contains('APPLICATION_MODEL')
        result.stderr.contains('SECRET_AUTHORED_IO') == !flags.empty
        result.stderr.contains(type.name) == !flags.empty
        lock().bytes == reviewed
        new File(output, 'old').text == 'complete old output'
        !new File(directory, '.output.schelm-backup').exists()
        !new File(directory, '.output.schelm-staging').exists()

        where:
        [type, flags] << [[java.io.FileNotFoundException, java.nio.file.FileSystemException], [[], ['-st']]].combinations()
    }

    def 'changed #role at the same #locator fails resolve while render replays pins and explicit write preserves the reviewed digest'() {
        given:
        File source = product(role)
        if (locator == 'file URL') {
            File descriptor = new File(checkout, role == 'application' ? 'schelm.yaml' : 'ops.schelm.yaml')
            descriptor.text = descriptor.text.replace('packages/' + source.name, source.toURI().toString())
        }
        byte[] reviewed = lock(role).bytes
        byte[] original = source.bytes
        String expected = sha256(original)
        File output = new File(directory, 'rendered')
        def rendered = invoke(checkout, 'render', ['-s', 'test', '-o', output.absolutePath])
        assert rendered.exit == 0 : rendered.stderr
        byte[] previousOutput = new File(output, 'application.yaml').bytes
        assert invoke(checkout, 'resolve').exit == 0
        rebuild(source, role)
        String actual = sha256(source.bytes)
        // Validate replacement structure without ever evaluating its Scripts or Models.
        ProductArchive.validate(source.toPath())
        assert expected != actual

        when:
        def conflict = invoke(checkout, 'resolve')
        def write = invoke(checkout, 'resolve', writeOptions(role))

        then:
        digestFailure(conflict, role, expected, actual, '[RESOLUTION]')
        conflict.stderr.contains(source.toString())
        conflict.stderr.contains('publish and select a new Package version')
        digestFailure(write, role, expected, actual, '[RESOLUTION]')
        lock(role).bytes == reviewed
        new File(output, 'application.yaml').bytes == previousOutput
        !new File(checkout, '.schelm/prepared/' + actual).exists()
        !conflict.stderr.contains('REPLACEMENT_SCRIPT_EXECUTED')

        when:
        def replay = invoke(checkout, 'render', ['-s', 'test'])
        def schemas = invoke(checkout, 'schemas')

        then:
        replay.exit == 0
        schemas.exit == 0
        schemas.stdout.empty
        lock(role).bytes == reviewed
        replay.stdout.bytes == previousOutput
        !replay.stdout.contains('LOCAL_REBUILD_B')
        !replay.stderr.contains('REPLACEMENT_SCRIPT_EXECUTED')

        when:
        deleteTree(new File(checkout, '.schelm/packages').toPath())
        File model = new File(checkout, 'models/test.environment.groovy')
        String originalModel = model.text
        model.text += "\nprintln 'MODEL_MUST_NOT_EXECUTE'\n"
        def coldResolve = invoke(checkout, 'resolve')
        def coldRender = invoke(checkout, 'render', ['-s', 'test', '-o', output.absolutePath])

        then:
        digestFailure(coldResolve, role, expected, actual, '[RESOLUTION]')
        coldRender.exit == 6
        coldRender.stdout.empty
        coldRender.stderr.contains('Missing locally resolved Package archive')
        !coldResolve.stderr.contains('MODEL_MUST_NOT_EXECUTE')
        !coldRender.stderr.contains('MODEL_MUST_NOT_EXECUTE')
        !coldRender.stderr.contains('REPLACEMENT_SCRIPT_EXECUTED')
        lock(role).bytes == reviewed
        new File(output, 'application.yaml').bytes == previousOutput
        !new File(checkout, '.schelm/prepared/' + actual).exists()

        when:
        model.text = originalModel
        // Restore the original reviewed source, then recover the selected cache.
        source.bytes = original
        def recovered = invoke(checkout, 'resolve')
        def selected = invoke(checkout, 'render', ['-s', 'test'])

        then:
        recovered.exit == 0
        selected.exit == 0
        lock(role).bytes == reviewed
        selected.stdout.bytes == previousOutput

        when:
        assert source.delete()
        def unavailable = invoke(checkout, 'resolve')
        def offline = invoke(checkout, 'render', ['-s', 'test'])
        def offlineSchemas = invoke(checkout, 'schemas')

        then:
        unavailable.exit == 4
        unavailable.stdout.empty
        unavailable.stderr.contains('Cannot read local source for ' + role + ' Package')
        unavailable.stderr.contains('complete verified ZIP')
        offline.exit == 0
        offlineSchemas.exit == 0
        offlineSchemas.stdout.empty
        offline.stdout == selected.stdout
        lock(role).bytes == reviewed

        where:
        role          | locator
        'application' | 'path'
        'operations'    | 'file URL'
    }

    def '#role #input manipulation stops before Model execution and preserves reviewed output'() {
        given:
        File output = new File(directory, 'rendered')
        output.mkdirs()
        new File(output, 'old.txt').text = 'complete previous destination'
        File model = new File(checkout, 'models/test.environment.groovy')
        model.text += "\nprintln 'MODEL_MUST_NOT_EXECUTE'\n"
        byte[] reviewed = lock(role).bytes
        String expected = sha256(product(role).bytes)
        File target = input == 'cache' ? new File(checkout, '.schelm/packages/' + expected + '/product.zip') :
            new File(checkout, '.schelm/prepared/' + expected + '/package.yaml')
        target.text = 'tampered bytes'

        when:
        def rejected = invoke(checkout, 'render', ['-s', 'test', '-o', output.absolutePath])
        def resolved = invoke(checkout, 'resolve')

        then:
        rejected.exit == 6
        rejected.stdout.empty
        !rejected.stderr.contains('MODEL_MUST_NOT_EXECUTE')
        rejected.stderr.contains('[LOCK]')
        resolved.exit == 6
        resolved.stdout.empty
        lock(role).bytes == reviewed
        new File(output, 'old.txt').text == 'complete previous destination'
        output.list().toList() == ['old.txt']
        target.text == 'tampered bytes'
        input != 'cache' || digestFailure(rejected, role, expected, sha256(target.bytes), '[LOCK]')
        input != 'cache' || rejected.stderr.contains('cached archive ' + target.canonicalPath)

        where:
        [role, input] << [['application', 'operations'], ['cache', 'prepared']].combinations()
    }

    private File lock(String role = 'application') {
        new File(checkout, role == 'application' ? 'locks/test/deployments/acme-order.lock' : 'locks/test/operations/default.lock')
    }
    private static List<String> writeOptions(String role) {
        role == 'application' ? ['--write-lock'] : ['--operations', 'default', '--write-lock']
    }
    private File product(String role) {
        new File(checkout, 'packages/' + (role == 'application' ? 'order' : 'ops') + '-package-0.1.0-SNAPSHOT.zip')
    }
    private static boolean digestFailure(Map result, String role, String expected, String actual, String category) {
        assert result.exit == 6
        assert result.stdout.empty
        assert result.stderr.contains(role + ' Package')
        assert result.stderr.contains('expected SHA-256 ' + expected)
        assert result.stderr.contains('actual SHA-256 ' + actual)
        assert result.stderr.contains(category)
        assert !result.stderr.contains('at com.blackbuild.')
        assert !result.stderr.contains('at io.schelm.')
        true
    }

    /** A valid same-coordinate product with changed authoritative text and matching BOM hashes. */
    private static void rebuild(File source, String role) {
        Map<String, byte[]> members = [:]
        new ZipFile(source).withCloseable { archive ->
            archive.entries().each { entry ->
                if (!entry.directory) members[entry.name] = archive.getInputStream(entry).withCloseable { it.bytes }
            }
        }
        if (role == 'application') {
            String entry = 'render/10-order.render.groovy'
            String text = new String(members[entry], 'UTF-8')
            String call = 'SupplierRender.renderConfig(this, OrderViews.from(metadata, order))'
            assert text.contains(call)
            members[entry] = text.replace(call, """def view = OrderViews.from(metadata, order)
view.configEntries = view.configEntries + ['LOCAL_REBUILD_B':'selected']
SupplierRender.renderConfig(this, view)
println 'REPLACEMENT_SCRIPT_EXECUTED'""").getBytes('UTF-8')
            def bom = new JsonSlurper().parse(members['metadata/sbom.cdx.json'])
            def component = bom.components.find { it['bom-ref'] == entry }
            assert component != null
            component.hashes = [[alg: 'SHA-256', content: sha256(members[entry])]]
            members['metadata/sbom.cdx.json'] = JsonOutput.toJson(bom).getBytes('UTF-8')
        } else members['package.yaml'] = (new String(members['package.yaml'], 'UTF-8') + '\n# local rebuild B\n').getBytes('UTF-8')
        new ZipOutputStream(Files.newOutputStream(source.toPath())).withCloseable { output ->
            members.each { name, bytes ->
                def entry = new ZipEntry(name); entry.time = 0L
                output.putNextEntry(entry); output.write(bytes); output.closeEntry()
            }
        }
    }
    private static String sha256(byte[] bytes) { HexFormat.of().formatHex(MessageDigest.getInstance('SHA-256').digest(bytes)) }
    private static void copyTree(File source, File target) {
        source.eachFileRecurse { file ->
            File destination = new File(target, source.toPath().relativize(file.toPath()).toString())
            if (file.directory) destination.mkdirs()
            else { destination.parentFile.mkdirs(); destination.bytes = file.bytes }
        }
    }
    private static void deleteTree(Path root) {
        Files.walk(root).withCloseable { paths -> paths.sorted(Comparator.reverseOrder()).forEach { Files.delete(it) } }
    }
    private static Map invoke(File checkout, String verb, List<String> options = []) {
        File stdout = new File(checkout.parentFile, UUID.randomUUID().toString() + '.out')
        File stderr = new File(checkout.parentFile, UUID.randomUUID().toString() + '.err')
        Process process = new ProcessBuilder(JourneyJava.command() + ['-jar', System.getProperty('schelm.cli.jar'),
            verb] + (options.contains('--operations') ? ['--checkout', checkout.absolutePath] : [checkout.absolutePath]) + (verb in ['resolve', 'schemas'] ? ['-s', 'test'] : []) + options).directory(checkout.parentFile).redirectOutput(stdout).redirectError(stderr).start()
        try {
            assert process.waitFor(45, TimeUnit.SECONDS): 'CLI did not exit'
            [exit: process.exitValue(), stdout: stdout.getText('UTF-8'), stderr: stderr.getText('UTF-8')]
        } finally { if (process.alive) process.destroyForcibly() }
    }
}
