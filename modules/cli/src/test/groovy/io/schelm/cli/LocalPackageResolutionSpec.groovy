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
        new File(baseline, 'schelm.yaml').bytes = new File(fixture, 'schelm.yaml').bytes
        def resolved = invoke(baseline, 'resolve')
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
        def result = invoke(checkout, 'render', ['-e', 'test', '-o', output.absolutePath])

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
                : invoke(checkout, 'render', ['-e', 'test', '-o', output.absolutePath])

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
        def result = invoke(checkout, 'render', ['-e', 'test', '-o', output.absolutePath])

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
        def result = invoke(checkout, 'render', ['-e', 'test', '-o', output.absolutePath] + flags)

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

    def 'changed #role at the same #locator fails resolve while render replays pins and lock-only reset selects B'() {
        given:
        File source = product(role)
        if (locator == 'file URL') {
            File descriptor = new File(checkout, 'schelm.yaml')
            descriptor.text = descriptor.text.replace('packages/' + source.name, source.toURI().toString())
        }
        byte[] reviewed = lock().bytes
        byte[] original = source.bytes
        String expected = sha256(original)
        File output = new File(directory, 'rendered')
        def rendered = invoke(checkout, 'render', ['-e', 'test', '-o', output.absolutePath])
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

        then:
        digestFailure(conflict, role, expected, actual, '[RESOLUTION]')
        conflict.stderr.contains(source.toString())
        conflict.stderr.contains('remove only schelm.lock')
        lock().bytes == reviewed
        new File(output, 'application.yaml').bytes == previousOutput
        !new File(checkout, '.schelm/prepared/' + actual).exists()
        !conflict.stderr.contains('REPLACEMENT_SCRIPT_EXECUTED')

        when:
        def replay = invoke(checkout, 'render', ['-e', 'test'])
        def schemas = invoke(checkout, 'schemas')

        then:
        replay.exit == 0
        schemas.exit == 0
        schemas.stdout.empty
        lock().bytes == reviewed
        replay.stdout.bytes == previousOutput
        !replay.stdout.contains('LOCAL_REBUILD_B')
        !replay.stderr.contains('REPLACEMENT_SCRIPT_EXECUTED')

        when:
        deleteTree(new File(checkout, '.schelm/packages').toPath())
        File model = new File(checkout, 'models/environments.acme-platform-environments.groovy')
        String originalModel = model.text
        model.text += "\nprintln 'MODEL_MUST_NOT_EXECUTE'\n"
        def coldResolve = invoke(checkout, 'resolve')
        def coldRender = invoke(checkout, 'render', ['-e', 'test', '-o', output.absolutePath])

        then:
        digestFailure(coldResolve, role, expected, actual, '[RESOLUTION]')
        coldRender.exit == 6
        coldRender.stdout.empty
        coldRender.stderr.contains('run resolve and review the lock')
        !coldResolve.stderr.contains('MODEL_MUST_NOT_EXECUTE')
        !coldRender.stderr.contains('MODEL_MUST_NOT_EXECUTE')
        !coldRender.stderr.contains('REPLACEMENT_SCRIPT_EXECUTED')
        lock().bytes == reviewed
        new File(output, 'application.yaml').bytes == previousOutput
        !new File(checkout, '.schelm/prepared/' + actual).exists()

        when:
        model.text = originalModel
        // Restore A's archive after the cold-cache controls, then remove only the lock.
        File previousCache = new File(checkout, '.schelm/packages/' + expected + '/product.zip')
        previousCache.parentFile.mkdirs()
        previousCache.bytes = original
        // Recreate only the lock. Old prepared/cache state is deliberately retained.
        assert lock().delete()
        def repinned = invoke(checkout, 'resolve')
        def selected = invoke(checkout, 'render', ['-e', 'test'])

        then:
        repinned.exit == 0
        repinned.stdout.empty
        selected.exit == 0
        lock().text.contains(role + '.sha256=' + actual)
        previousCache.bytes == original
        role == 'application' ? selected.stdout.contains('LOCAL_REBUILD_B') : selected.stdout.bytes == previousOutput
        role == 'application' ? selected.stderr.contains('REPLACEMENT_SCRIPT_EXECUTED') : true

        when:
        byte[] updatedLock = lock().bytes
        assert source.delete()
        def unavailable = invoke(checkout, 'resolve')
        def offline = invoke(checkout, 'render', ['-e', 'test'])
        def offlineSchemas = invoke(checkout, 'schemas')

        then:
        unavailable.exit == 4
        unavailable.stdout.empty
        unavailable.stderr.contains('Cannot read local source for ' + role + ' Package')
        unavailable.stderr.contains('verified pinned cache replay')
        offline.exit == 0
        offlineSchemas.exit == 0
        offlineSchemas.stdout.empty
        offline.stdout == selected.stdout
        lock().bytes == updatedLock

        where:
        role          | locator
        'application' | 'path'
        'operator'    | 'file URL'
    }

    def '#role #input manipulation stops before Model execution and preserves reviewed output'() {
        given:
        File output = new File(directory, 'rendered')
        output.mkdirs()
        new File(output, 'old.txt').text = 'complete previous destination'
        File model = new File(checkout, 'models/environments.acme-platform-environments.groovy')
        model.text += "\nprintln 'MODEL_MUST_NOT_EXECUTE'\n"
        byte[] reviewed = lock().bytes
        String expected = sha256(product(role).bytes)
        File target = input == 'cache' ? new File(checkout, '.schelm/packages/' + expected + '/product.zip') :
            new File(checkout, '.schelm/prepared/' + expected + '/package.yaml')
        target.text = 'tampered bytes'

        when:
        def rejected = invoke(checkout, 'render', ['-e', 'test', '-o', output.absolutePath])
        def resolved = invoke(checkout, 'resolve')

        then:
        rejected.exit == 6
        rejected.stdout.empty
        !rejected.stderr.contains('MODEL_MUST_NOT_EXECUTE')
        rejected.stderr.contains('[LOCK]')
        resolved.exit == 6
        resolved.stdout.empty
        lock().bytes == reviewed
        new File(output, 'old.txt').text == 'complete previous destination'
        output.list().toList() == ['old.txt']
        target.text == 'tampered bytes'
        input != 'cache' || digestFailure(rejected, role, expected, sha256(target.bytes), '[LOCK]')
        input != 'cache' || rejected.stderr.contains('cached archive ' + target)

        where:
        [role, input] << [['application', 'operator'], ['cache', 'prepared']].combinations()
    }

    private File lock() { new File(checkout, 'schelm.lock') }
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
            assert text.contains('SupplierRender.renderConfig(this, OrderViews.from(metadata, names, model))')
            members[entry] = (text.replace('SupplierRender.renderConfig(this, OrderViews.from(metadata, names, model))', "def view = OrderViews.from(metadata, names, model)\nview.configEntries = view.configEntries + ['LOCAL_REBUILD_B':'selected']\nSupplierRender.renderConfig(this, view)") +
                "\nprintln 'REPLACEMENT_SCRIPT_EXECUTED'\n").getBytes('UTF-8')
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
            verb, checkout.absolutePath] + options).directory(checkout.parentFile).redirectOutput(stdout).redirectError(stderr).start()
        try {
            assert process.waitFor(45, TimeUnit.SECONDS): 'CLI did not exit'
            [exit: process.exitValue(), stdout: stdout.getText('UTF-8'), stderr: stderr.getText('UTF-8')]
        } finally { if (process.alive) process.destroyForcibly() }
    }
}
