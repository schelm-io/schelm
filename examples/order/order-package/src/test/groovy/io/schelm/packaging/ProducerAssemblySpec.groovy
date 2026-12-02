// SPDX-License-Identifier: Apache-2.0
package io.schelm.packaging

import spock.lang.Shared
import spock.lang.Specification
import spock.lang.TempDir

import java.nio.file.Files
import java.nio.file.Path
import java.util.jar.JarFile
import java.util.zip.ZipFile

class ProducerAssemblySpec extends Specification {
    @Shared @TempDir File unmodifiedProducer
    @TempDir File checkout
    @Shared File fixture = new File(System.getProperty('schelm.packaging.fixture'))

    def setupSpec() {
        copyTree(fixture.toPath(), unmodifiedProducer.toPath())
        execute(unmodifiedProducer, false, 'publishFixtures')
    }

    def setup() {
        copyTree(fixture.toPath(), checkout.toPath())
    }

    private void usePublishedFixtures() {
        copyTree(unmodifiedProducer.toPath().resolve('build/repository'), checkout.toPath().resolve('build/repository'))
    }

    private static void copyTree(Path source, Path destination) {
        Files.walk(source).withCloseable { paths ->
            paths.forEach { path ->
                Path target = destination.resolve(source.relativize(path))
                if (Files.isDirectory(path)) Files.createDirectories(target)
                else Files.copy(path, target)
            }
        }
    }

    def 'producer preserves ordinary transitive POM JARs and discovers separate service and Groovy extension metadata'() {
        when:
        usePublishedFixtures()
        build('verifyPackageAssembly')
        def libraries = materializeLibraries()

        then:
        def dependencyReport = new File(checkout, 'build/reports/package-dependencies.txt').text
        assert dependencyReport.contains('ordinary:private-library:1')
        assert dependencyReport.contains('ordinary:helper:1')
        assert ['bundled', 'providedRuntime', 'providedOperator', 'environmentOwner'].every { dependencyReport.contains(it) }
        def archive = new ZipFile(product())
        try {
            assert archive.entries().toList().findAll { !it.directory }*.name.toSet() ==
                ['package.yaml', 'metadata/sbom.cdx.json', 'lib/helper-1.jar', 'lib/private-library-1.jar'].toSet()
            assert text(archive, 'package.yaml').contains('jar: "lib/private-library-1.jar"')
            assert text(archive, 'package.yaml').contains('representation: "compiled"')
            def bom = new groovy.json.JsonSlurper().parseText(text(archive, 'metadata/sbom.cdx.json'))
            def libraryComponent = bom.components.find { it.purl == 'pkg:maven/ordinary/private-library@1' }
            def helperComponent = bom.components.find { it.purl == 'pkg:maven/ordinary/helper@1' }
            assert libraryComponent && helperComponent
            assert !libraryComponent.isExternal && !helperComponent.isExternal
            assert libraryComponent.evidence.occurrences*.location == ['lib/private-library-1.jar']
            assert bom.dependencies.find { it.ref == libraryComponent.'bom-ref' }.dependsOn == [helperComponent.'bom-ref']
            assert !bom.dependencies.find { it.ref == 'schelm-package' }.dependsOn.contains(helperComponent.'bom-ref')
            assert libraryComponent.externalReferences.find { it.type == 'vcs' }.url == 'https://github.com/schelm-io/schelm'
            assert helperComponent.hashes == [[alg: 'SHA-256', content:
                java.security.MessageDigest.getInstance('SHA-256').digest(archive.getInputStream(archive.getEntry('lib/helper-1.jar')).bytes).encodeHex().toString()]]
        } finally { archive.close() }
        libraries.each { file ->
            assert Arrays.equals(file.bytes, new File(checkout, "build/repository/ordinary/${file.name.startsWith('helper-') ? 'helper' : 'private-library'}/1/${file.name}").bytes)
        }
        def library = new JarFile(libraries.find { it.name == 'private-library-1.jar' })
        def helper = new JarFile(libraries.find { it.name == 'helper-1.jar' })
        try {
            assert !library.getJarEntry('META-INF/schelm/package.properties')
            assert !helper.getJarEntry('META-INF/schelm/package.properties')
            assert text(library, 'META-INF/services/fixture.Service').trim() == 'fixture.Root'
            assert text(helper, 'META-INF/services/fixture.Service').trim() == 'fixture.Helper'
            assert text(library, 'META-INF/groovy/org.codehaus.groovy.runtime.ExtensionModule').contains('moduleName=ordinary-library')
            assert text(helper, 'META-INF/groovy/org.codehaus.groovy.runtime.ExtensionModule').contains('moduleName=ordinary-helper')
        } finally { library.close(); helper.close() }
        def loader = new URLClassLoader(libraries.collect { it.toURI().toURL() } as URL[], (ClassLoader) null)
        try {
            assert loader.loadClass('fixture.Root').getMethod('render').invoke(null) == 'ordinary private dependency'
            def service = loader.loadClass('fixture.Service')
            assert ServiceLoader.load(service, loader).collect { it.value() }.toSet() == ['root-service', 'helper-service'].toSet()
        } finally { loader.close() }
        // Fresh provided Groovy discovers both unchanged JAR descriptors normally.
        def classpath = libraries*.absolutePath.join(File.pathSeparator) + File.pathSeparator +
            new File(GroovyShell.protectionDomain.codeSource.location.toURI()).absolutePath
        def host = new ProcessBuilder(new File(System.getProperty('java.home'), 'bin/java').absolutePath,
            '-cp', classpath, 'groovy.ui.GroovyMain', '-e', "print 'a'.banner() + ':' + 'b'.suffix()")
            .redirectErrorStream(true).start()
        def output = host.inputStream.getText('UTF-8')
        assert host.waitFor() == 0 : output
        assert output == 'root:a:helper:b'
    }

    def 'an explicitly provided ordinary contract is excluded from product membership'() {
        when:
        usePublishedFixtures()
        build('verifyPackageAssembly', '-PprovideHelper=true')

        then:
        def report = new File(checkout, 'build/reports/package-dependencies.txt').text
        assert report.substring(report.indexOf('providedRuntime')).contains('ordinary:helper:1')
        def archive = new ZipFile(product())
        try {
            assert archive.getEntry('lib/private-library-1.jar')
            assert !archive.getEntry('lib/helper-1.jar')
            def bom = new groovy.json.JsonSlurper().parseText(text(archive, 'metadata/sbom.cdx.json'))
            def helper = bom.components.find { it.purl == 'pkg:maven/ordinary/helper@1' }
            def library = bom.components.find { it.purl == 'pkg:maven/ordinary/private-library@1' }
            assert helper.isExternal && helper.scope == 'required'
            assert !helper.hashes && !helper.evidence
            assert bom.dependencies.find { it.ref == library.'bom-ref' }.dependsOn == [helper.'bom-ref']
        } finally { archive.close() }
    }

    def 'ordinary ZIP generation does not run repeat generation and verification retains both archives'() {
        given:
        usePublishedFixtures()

        when:
        def output = build('packageZip')

        then:
        new File(checkout, 'build/package-sbom/sbom.cdx.json').isFile()
        !new File(checkout, 'build/package-sbom-repeat/sbom.cdx.json').exists()
        !output.contains('> Task :repeatPackageSbom')
        !output.contains('> Task :repeatPackageZip')

        when:
        def verified = build('verifyPackageAssembly')

        then:
        verified.contains('> Task :repeatPackageSbom')
        new File(checkout, 'build/package-sbom-repeat/sbom.cdx.json').isFile()
        Files.mismatch(product().toPath(), new File(checkout, 'build/package-repeat/fixture-package-1.zip').toPath()) == -1
    }

    def 'provided subtraction rejects different classifiers artifacts and versions rather than dropping bundled code'() {
        given:
        usePublishedFixtures()

        expect:
        failedBuild('packageZip', property).contains(message)
        !product().exists()

        where:
        property                             | message
        '-PprovidedClassifier=true'          | 'Provided artifact differs from bundled selection'
        '-PprovidedArtifactType=true'        | 'Provided artifact differs from bundled selection'
        '-PdualProvidedClassifiers=true'     | 'Unsupported SBOM dependency evidence: multiple selected artifacts'
        '-PprovidedVersionMismatch=true'     | 'disagrees with provided 1'
    }

    def 'repeat ZIP independently generates its BOM without running normal BOM generation'() {
        given:
        usePublishedFixtures()

        when:
        def output = build('repeatPackageZip')

        then:
        new File(checkout, 'build/package-sbom-repeat/sbom.cdx.json').isFile()
        !new File(checkout, 'build/package-sbom/sbom.cdx.json').exists()
        !product().exists()
        !output.readLines().any { it == '> Task :writePackageSbom' || it.startsWith('> Task :writePackageSbom ') }
    }

    def 'a unique classifier artifact retains its real identity and dependency edge'() {
        given:
        usePublishedFixtures()

        when:
        build('verifyPackageAssembly', '-PsingleClassifier=true')

        then:
        new ZipFile(product()).withCloseable { zip ->
            def bom = new groovy.json.JsonSlurper().parseText(text(zip, 'metadata/sbom.cdx.json'))
            def library = bom.components.find { it.purl == 'pkg:maven/ordinary/private-library@1?classifier=selected' }
            def helper = bom.components.find { it.purl == 'pkg:maven/ordinary/helper@1' }
            assert library.evidence.occurrences*.location == ['lib/private-library-1-selected.jar']
            assert bom.dependencies.find { it.ref == library.'bom-ref' }.dependsOn == [helper.'bom-ref']
            true
        }
    }

    def 'artifactless runtime intermediates fail explicitly instead of losing a known selected path'() {
        given:
        build('publishFixtures', '-PartifactlessBridge=true')

        when:
        def reportOutput = build('packageDependencyReport', '-PartifactlessBridge=true')
        def output = failedBuild('packageZip', '-PartifactlessBridge=true')

        then:
        reportOutput.contains('packageDependencyReport')
        def report = new File(checkout, 'build/reports/package-dependencies.txt').text
        report.contains("project ':bridge'") && report.contains("project ':helper'")
        output.contains('Unsupported SBOM dependency evidence: runtime path through artifactless component')
        !product().exists()
    }

    def 'ambiguous selected variant and classifier evidence fails before an invented graph is emitted'() {
        given:
        usePublishedFixtures()
        if (property == '-PdualClassifiers=true') {
            new JarFile(new File(checkout, 'build/repository/ordinary/private-library/1/private-library-1-auxiliary.jar')).withCloseable { jar ->
                assert !jar.entries().toList().any { it.name.endsWith('.class') }
                assert jar.getEntry('ordinary-data.txt')
            }
        }

        expect:
        failedBuild('packageZip', property).contains(message)
        !product().exists()

        where:
        property                          | message
        '-PdualVariants=true'             | 'Unsupported SBOM dependency evidence: multiple selected artifacts'
        '-PdualClassifiers=true'          | 'Unsupported SBOM dependency evidence: multiple selected artifacts'
        '-PaliasedArtifacts=true'        | 'Unsupported SBOM dependency evidence: multiple selected artifacts'
        '-PvariantContextMismatch=true'   | 'Unsupported SBOM dependency evidence: distinct selected variants across configurations'
    }

    def 'standalone Operator includes its own unchanged JAR and ordinary implementation closure'() {
        when:
        usePublishedFixtures()
        build('verifyPackageAssembly', '-PstandaloneOperator=true')

        then:
        def libraries = materializeLibraries()
        def own = libraries.find { it.name == 'private-closure-fixture-1.jar' }
        assert own
        assert Arrays.equals(own.bytes, new File(checkout, 'build/libs/private-closure-fixture-1.jar').bytes)
        new ZipFile(product()).withCloseable { zip ->
            def bom = new groovy.json.JsonSlurper().parseText(text(zip, 'metadata/sbom.cdx.json'))
            def component = bom.components.find { it.evidence?.occurrences*.location == ['lib/private-closure-fixture-1.jar'] }
            assert component.name == 'private-closure-fixture' && component.version == '1'
            assert !component.purl // No published thin-JAR identity was declared by this fixture.
            def library = bom.components.find { it.purl == 'pkg:maven/ordinary/private-library@1' }
            assert bom.dependencies.find { it.ref == component.'bom-ref' }.dependsOn == [library.'bom-ref']
            true
        }
        def loader = new URLClassLoader(libraries.collect { it.toURI().toURL() } as URL[], (ClassLoader) null)
        try {
            assert loader.loadClass('fixture.Standalone').getMethod('render').invoke(null) == 'ordinary private dependency'
        } finally { loader.close() }
    }

    def 'same-named ordinary resources and thin descriptors coexist unchanged in separate JARs'() {
        given:
        new File(checkout, 'helper/src/main/resources/ordinary-data.txt').text = 'Helper-owned text'
        def privateDescriptor = new File(checkout, 'helper/src/main/resources/META-INF/schelm/package.properties')
        privateDescriptor.parentFile.mkdirs()
        privateDescriptor.text = 'id=incidental-thin-metadata\n'

        when:
        build('publishFixtures')
        build('verifyPackageAssembly')

        then:
        def libraries = materializeLibraries()
        def helper = new JarFile(libraries.find { it.name == 'helper-1.jar' })
        def library = new JarFile(libraries.find { it.name == 'private-library-1.jar' })
        try {
            assert text(helper, 'ordinary-data.txt') == 'Helper-owned text'
            assert text(library, 'ordinary-data.txt') == 'Private resource survives final assembly.\n'
            assert text(helper, 'META-INF/schelm/package.properties') == 'id=incidental-thin-metadata\n'
        } finally { helper.close(); library.close() }
    }

    def 'duplicate classes across unchanged private JARs fail even for identical bytes'() {
        given:
        usePublishedFixtures()
        def duplicate = new File(checkout, 'helper/src/main/resources/fixture/Root.class')
        duplicate.parentFile.mkdirs()
        def source = new JarFile(new File(checkout, 'build/repository/ordinary/private-library/1/private-library-1.jar'))
        try { duplicate.bytes = source.getInputStream(source.getJarEntry('fixture/Root.class')).bytes }
        finally { source.close() }
        build('publishFixtures')

        expect:
        failedBuild('verifyPackageAssembly').contains('Colliding class fixture/Root.class')
    }

    def 'ambiguous archive filenames and wrong role owners fail'() {
        given:
        usePublishedFixtures()
        def duplicate = new File(checkout, 'collision/helper-1.jar')
        duplicate.parentFile.mkdirs()
        duplicate.bytes = new File(checkout, 'build/repository/ordinary/helper/1/helper-1.jar').bytes

        expect:
        failedBuild('verifyPackageAssembly', property).contains(message)

        where:
        property               | message
        '-PnameCollision=true' | 'Ambiguous or unsupported bundled JAR filename'
        '-PwrongRole=true'     | 'Missing environmentType in its declared environmentJar'
        '-PwrongTarget=true'   | 'Missing targetTypes class in its declared targetsJar'
    }

    def 'provided Operator id matches the actually resolved compile contract'() {
        given:
        usePublishedFixtures()

        expect:
        failedBuild('verifyPackageAssembly', '-PoperatorMismatch=true').contains('Provided Operator id differs')
    }

    def 'hidden renderer text and unsupported JAR loading features fail producer qualification'() {
        given:
        if (resource) {
            def file = new File(checkout, 'helper/src/main/resources/' + resource)
            file.parentFile.mkdirs()
            file.text = 'unexpected private resource'
        }
        if (manifestAttribute) new File(checkout, 'build.gradle') << "\nproject(':helper') { tasks.named('jar') { manifest { attributes('$manifestAttribute': '$manifestValue') } } }\n"
        build('publishFixtures')

        expect:
        failedBuild('verifyPackageAssembly').contains(message)

        where:
        resource                                               | manifestAttribute | manifestValue | message
        'META-INF/schelm/render/hidden.groovy'                    | null              | null          | 'Hidden Package Script/helper resource'
        'META-INF/INDEX.LIST'                                    | null              | null          | 'Implicit JAR index'
        'META-INF/versions/21/fixture/Extra.class'                | null              | null          | 'Multi-release Package classes'
        'META-INF/EXAMPLE.SF'                                    | null              | null          | 'Signed JAR'
        null                                                    | 'Sealed'          | 'true'        | 'Sealed JAR'
        null                                                    | 'Class-Path'      | 'hidden.jar'  | 'Implicit JAR Class-Path'
    }

    def 'actual Gradle producer verification rejects a structurally valid ZIP whose private manifest violates runtime preflight'() {
        given:
        // Ordinary valid JAR metadata, beyond the production manifest allowance.
        // Keep the runtime limit solely in runtime: this fixture intentionally
        // uses a larger input rather than duplicating a limit in the verifier.
        new File(checkout, 'build.gradle') << "\nproject(':helper') { tasks.named('jar') { manifest { attributes('Large-Input': 'x' * 100_000) } } }\n"
        build('publishFixtures')
        build('packageZip')

        when:
        def output = failedBuild('verifyPackageAssembly')

        then:
        output.contains('Excessive inner JAR expansion')
        output.contains('ProductArchive')
        new ZipFile(product()).withCloseable { zip -> zip.getEntry('package.yaml') != null }
        println 'Actual Gradle Runtime rejection: ' + output.readLines().find { it.contains('Excessive inner JAR expansion') }
    }

    private File product() { new File(checkout, 'build/distributions/fixture-package-1.zip') }
    private List<File> materializeLibraries() {
        def result = []
        def archive = new ZipFile(product())
        try {
            archive.entries().toList().findAll { !it.directory && it.name.startsWith('lib/') }.sort { it.name }.each { entry ->
                def file = new File(checkout, 'materialized/' + entry.name)
                file.parentFile.mkdirs()
                file.bytes = archive.getInputStream(entry).bytes
                result.add(file)
            }
        } finally { archive.close() }
        result
    }
    private String build(String... args) { execute(checkout, false, *args) }
    private String failedBuild(String... args) { execute(checkout, true, *args) }
    private String execute(File projectDir, boolean failure, String... args) {
        if (args.contains('verifyPackageAssembly')) args = ['packageDependencyReport', *args] as String[]
        def command = [System.getProperty('schelm.packaging.wrapper'), '-p', projectDir.absolutePath] +
            (args as List) + ['--offline', '--console=plain', '--max-workers=2',
                '-Dmaven.repo.local=' + System.getProperty('schelm.packaging.maven')]
        def process = new ProcessBuilder(command).directory(projectDir).redirectErrorStream(true).start()
        String output = process.inputStream.getText('UTF-8')
        int status = process.waitFor()
        assert failure ? status != 0 : status == 0 : output
        output
    }
    private static String text(ZipFile zip, String name) { zip.getInputStream(zip.getEntry(name)).withCloseable { it.getText('UTF-8') } }
}
