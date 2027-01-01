// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli

import spock.lang.Issue
import spock.lang.Requires
import spock.lang.See
import spock.lang.Shared
import spock.lang.Specification
import spock.lang.Tag
import spock.lang.TempDir

import java.nio.file.Files
import java.util.concurrent.TimeUnit
import java.util.jar.JarFile

/** Real final JAR, separate cwd, explicit env and closed stdin. Never a joined command string. */
class CliContractExecutableSpec extends Specification {
    @Shared @TempDir File cwd
    @Shared File scriptCheckout
    @Shared File checkout

    def setupSpec() {
        checkout = new File(cwd, '@checkout mit Leerzeichen Ü')
        File source = new File(System.getProperty('schelm.cli.fixtures'), 'worker')
        ['schelm.yaml', 'schelm-repo.yaml', 'ops.schelm.yaml', 'models', 'packages'].each { name ->
            def input = new File(source, name).toPath()
            Files.walk(input).withCloseable { paths -> paths.forEach { path ->
                def destination = checkout.toPath().resolve(source.toPath().relativize(path))
                if (Files.isDirectory(path)) Files.createDirectories(destination)
                else { Files.createDirectories(destination.parent); Files.copy(path, destination) }
            } }
        }
        ResolvedFixture.copyTree(source.toPath().resolve('locks/prod'), checkout.toPath().resolve('locks/prod'))
        def result = invoke(['resolve', checkout.name, '-s', 'test'])
        assert result.code == 0 : result.err
        assert result.out.empty
    }

    def 'actual Java 21 executable includes only intended CLI infrastructure and merged services'() {
        expect:
        new JarFile(System.getProperty('schelm.cli.jar')).withCloseable { jar ->
            assert jar.manifest.mainAttributes.getValue('Main-Class') == SchelmCli.name
            assert jar.manifest.mainAttributes.getValue('Implementation-Version') == null
            ['io/schelm/cli/', 'io/schelm/cli/invocation/'].each { path ->
                assert jar.manifest.getAttributes(path).getValue('Implementation-Version') == System.getProperty('schelm.cli.version')
            }
            assert jar.manifest.getAttributes('org/hibernate/validator/internal/util/').getValue('Implementation-Version') ==
                    System.getProperty('schelm.cli.validator.version')
            ['picocli/CommandLine.class', 'io/schelm/cli/invocation/Invocation.class',
             'io/schelm/cli/invocation/InvocationCli.class',
             'com/blackbuild/klum/cli/KlumCli.class',
             'com/blackbuild/klum/cli/logging/process-logback.xml',
             'META-INF/services/org.slf4j.spi.SLF4JServiceProvider',
             'org/slf4j/bridge/SLF4JBridgeHandler.class',
             'META-INF/services/org.codehaus.groovy.transform.ASTTransformation',
             'META-INF/services/com.blackbuild.klum.ast.runtime.PhaseAction',
             'META-INF/services/com.blackbuild.klum.ast.runtime.validation.InstanceValidator'].each { assert jar.getJarEntry(it) != null }
            assert jar.entries().toList().every { !it.name.contains('HierarchyProbe') && !it.name.contains('PublicationFailureLauncher') && !it.name.contains('DiagnosticFailureLauncher') && !it.name.startsWith('com/google/inject/') }
            assert jar.getInputStream(jar.getJarEntry('META-INF/services/org.slf4j.spi.SLF4JServiceProvider')).getText('UTF-8').trim() == 'ch.qos.logback.classic.spi.LogbackServiceProvider'
            assert jar.getJarEntry('META-INF/services/ch.qos.logback.classic.spi.Configurator') == null
            assert jar.getJarEntry('org/slf4j/impl/StaticLoggerBinder.class') == null
            assert jar.getJarEntry('io/schelm/cli/TechnicalTrace.class') == null
            def validators = jar.getInputStream(jar.getJarEntry('META-INF/services/com.blackbuild.klum.ast.runtime.validation.InstanceValidator')).withCloseable { it.getText('UTF-8') }
            assert validators.contains('JSR380Validator') && validators.contains('KlumMethodAnnotationsValidator')
            assert validators.readLines().count { it == 'io.schelm.runtime.ModelValidationObserver' } == 1
            def phases = jar.getInputStream(jar.getJarEntry('META-INF/services/com.blackbuild.klum.ast.runtime.PhaseAction')).withCloseable { it.getText('UTF-8') }
            assert phases.contains('DefaultPhase') && phases.contains('ValidationPhase')
            true
        }
    }

    def 'help/version #args succeeds with inaccessible inputs and invalid unused defaults'() {
        when:
        def result = invoke(args, [SCHELM_VERBOSITY: 'INVALID'])

        then:
        result.code == 0
        result.out.contains(expected)
        result.err.empty
        !result.out.contains('\u001b[')
        !new File(cwd, 'missing checkout/.schelm').exists()
        !new File(cwd, 'missing checkout/locks').exists()

        where:
        args                                                    | expected
        ['-h']                                                  | 'resolve'
        ['-V']                                                  | "schelm ${System.getProperty('schelm.cli.version')}"
        ['resolve', 'missing checkout', '--help']                 | '<checkout>'
        ['render', 'missing checkout', '--help']                  | '--stage'
        ['render', '--version']                                  | "schelm ${System.getProperty('schelm.cli.version')}"
        ['-q', 'render', '-vv', '-h']                             | '--output'
        ['-st', 'render', 'missing checkout', '--help']            | '--stacktrace'
        ['resolve', '-st', '--version']                          | "schelm ${System.getProperty('schelm.cli.version')}"
    }

    def 'shaded render help shows the authored descriptions and inherited diagnostics section'() {
        when:
        def result = invoke(['render', '--help'])

        then:
        result.code == 0
        result.err.empty
        result.out.replaceAll(/\s+/, ' ').contains('Select --release for checked directory publication.')
        result.out.contains('Explicit GitOps root.')
        result.out.contains('-s, --stage=<stage>')
        result.out.contains("Select a stage, or assert agreement with the repository's activeStage.")
        result.out.contains('-o, --output=<output>')
        result.out.replaceAll(/\s+/, ' ').contains(
                "Release output is fixed at published/releases/RELEASE/STAGE. For a deployment, override render.output or use '-' for stdout.")
        result.out.contains('Diagnostics' + System.lineSeparator() + 'Shared diagnostic inputs')
        result.out.indexOf('Diagnostics') < result.out.indexOf('--stacktrace')
        result.out.count('--stacktrace') == 1
        !result.out.contains('--level')
        def promote = invoke(['promote', '--help'])
        promote.out.contains('--to-version=<targetVersion>')
        !promote.out.contains('--targetVersion')
        !promote.out.contains('--stage')
    }

    def 'real resolve diagnostic selection #before #after overrides only supported fallback'() {
        when:
        def result = invoke(before + ['resolve', checkout.name, '-s', 'test'] + after, env)

        then:
        result.code == 0
        result.out.empty
        quiet ? !result.err.contains('Verified Package products') : result.err.contains('Verified Package products')
        (result.err =~ /(?m)^DEBUG .+ProcessLogging - Starting selected operation$/).find() == (detail != null)
        (result.err =~ /(?m)^TRACE .+ProcessLogging - Invocation model validated$/).find() == (detail == 'trace')
        if (quiet) assert result.err.empty
        else if (detail != null) assert (result.err =~ /(?m)^INFO .+ResolveHandler - Verified Package products for stage test \(optional locks\); local sources checked, HTTP sources may use verified cache$/).find()
        else assert result.err.contains('INFO Verified Package products for stage test (optional locks); local sources checked, HTTP sources may use verified cache\n')
        assert !result.err.contains('diagnostic level=')

        where:
        before          | after                      | env                          | quiet | detail
        []              | []                         | [:]                          | false | null
        ['-v']          | []                         | [SCHELM_VERBOSITY: 'INVALID'] | false | 'debug'
        ['-v']          | ['--verbose']              | [SCHELM_VERBOSITY: '']        | false | 'trace'
        []              | ['-vv']                    | [:]                          | false | 'trace'
        ['--verbose']   | ['--verbose', '-v']        | [:]                          | false | 'trace'
        []              | ['-q']                     | [SCHELM_VERBOSITY: 'trace']   | true  | null
        []              | []                         | [SCHELM_VERBOSITY: 'debug']   | false | 'debug'
        []              | []                         | [SCHELM_VERBOSITY: 'error']   | true  | null
        []              | []                         | [SCHELM_VERBOSITY: 'info']    | false | null
        []              | []                         | [SCHELM_VERBOSITY: 'trace']   | false | 'trace'
    }

    def 'actual argument/input status is #code for #args with empty stdout'() {
        when:
        def result = invoke(args, env)

        then:
        result.code == code
        result.out.empty
        !result.err.empty
        !result.err.contains('SYNTHETIC_SECRET')
        !result.err.contains('\u001b[')

        where:
        args                                                                     | env                           | code
        []                                                                       | [:]                           | 2
        ['unknown-SYNTHETIC_SECRET']                                              | [:]                           | 2
        ['render']                                                               | [:]                           | 3
        ['resolve', '.', '--verbosity=debug']                                     | [:]                           | 2
        ['resolve', '.', '--verbose=false']                                      | [:]                           | 2
        ['-q', 'resolve', '.', '-vv']                                             | [:]                           | 2
        ['render', '.', '-s', 'test', '--stage=prod']                              | [:]                           | 2
        ['render', '.', '--environment', 'dev']                                    | [:]                           | 2
        ['render', '.', '-e', 'dev']                                               | [:]                           | 2
        ['promote', 'package.zip', '--to-version', '1.0.0', '-o', 'out.zip',
         '--stage', 'dev']                                                         | [:]                           | 2
        ['render', '.', '-s', 'test', '-o', 'x', '--output=y']                      | [:]                           | 2
        ['render', '.', '-s', 'test', '-o']                                        | [:]                           | 2
        ['render', '.', '-s', '']                                                 | [:]                           | 3
        ['render', '.', '-s', 'test', '--output=']                                 | [:]                           | 3
        ['resolve', '.']                                                         | [SCHELM_VERBOSITY: ' info']    | 2
        ['resolve', '.']                                                         | [SCHELM_VERBOSITY: '']         | 2
        ['resolve', '.']                                                         | [SCHELM_VERBOSITY: 'INFO']     | 2
        ['resolve', '.']                                                         | [SCHELM_VERBOSITY: 'info ']    | 2
        ['resolve', '.']                                                         | [SCHELM_VERBOSITY: ' ']        | 2
        ['resolve', '.']                                                         | [SCHELM_VERBOSITY: 'unknown']  | 2
        ['-vvst', 'resolve', '.']                                                | [:]                           | 2
        ['resolve', '.', '--stacktrace=false']                                   | [:]                           | 2
        ['render', '.']                                                          | [SCHELM_ENVIRONMENT: 'test']   | 3
        ['resolve', '@nonexistent arguments file']                                | [:]                           | 4
    }

    def 'aliases equals and literal at path render exact bytes with no ambient deployment overrides'() {
        when:
        def result = invoke(['-v', 'render', '-s', 'prod', checkout.name, '--verbose', '-o', 'output mit Leerzeichen Ü'],
                [SCHELM_ENVIRONMENT: 'INVALID', SCHELM_OUTPUT: 'INVALID', SCHELM_PACKAGE: 'INVALID', SCHELM_DEPLOYMENT_ID: 'INVALID'])
        def stdout = invoke(['render', checkout.name, '--stage=prod'])

        then:
        result.code == 0
        result.out.empty
        (result.err =~ /(?m)^TRACE .+ProcessLogging - Invocation model validated$/).find()
        stdout.code == 0
        stdout.out.startsWith('---\n')
        new File(cwd, 'output mit Leerzeichen Ü/application.yaml').bytes == stdout.out.getBytes('UTF-8')
        !new File(cwd, 'INVALID').exists()
    }

    def 'end of options preserves a dash-leading checkout with spaces and Unicode'() {
        given:
        Files.createSymbolicLink(new File(cwd, '-checkout Ü').toPath(), checkout.toPath())

        when:
        def result = invoke(['resolve', '-s', 'test', '--', '-checkout Ü'])

        then:
        result.code == 0
        result.out.empty
    }

    def 'payload stdout is exact UTF-8 even with an explicitly different effective JVM default charset'() {
        given:
        File source = new File(System.getProperty('schelm.cli.fixtures'), 'worker')
        File selected = new File(cwd, 'charset-checkout')
        selected.mkdir()
        ResolvedFixture.copyTree(new File(source, 'packages').toPath(), new File(selected, 'packages').toPath())
        ResolvedFixture.copyTree(new File(source, 'models').toPath(), new File(selected, 'models').toPath())
        ResolvedFixture.copyConfig(source.toPath(), selected.toPath())
        String descriptor = new File(source, 'schelm.yaml').getText('UTF-8')
                .replaceAll('application: models/.*', 'application: charset.yaml')
        File project = new File(selected, 'ops.schelm.yaml')
        project.text = project.text.replace('models/test.environment.groovy', 'charset-env.groovy')
        new File(selected, 'schelm.yaml').setText(descriptor, 'UTF-8')
        String marker = 'Grüße 東京'
        new File(selected, 'charset.yaml').setText(new File(source, 'models/application.acme-worker-application.yaml')
                .getText('UTF-8').replace("version: '0.1.0'", "version: '" + marker + "'"), 'UTF-8')
        new File(selected, 'charset-env.groovy').setText(new File(source, 'models/test.environment.groovy')
                .getText('UTF-8') + "\nSystem.err.println('effective-charset=' + java.nio.charset.Charset.defaultCharset().name())\n", 'UTF-8')
        assert invoke(['resolve', selected.name, '-s', 'test']).code == 0
        def entry = ['-jar', System.getProperty('schelm.cli.jar')]
        def jvm = ['-Dfile.encoding=US-ASCII']

        when:
        def result = invoke(['render', selected.name, '-s', 'test'], [:], entry, jvm)
        def directory = invoke(['render', selected.name, '-s', 'test', '-o', 'charset-output'], [:], entry, jvm)

        then:
        assert result.code == 0 : result.err
        assert directory.code == 0 : directory.err
        result.err.contains('effective-charset=US-ASCII')
        directory.err.contains('effective-charset=US-ASCII')
        directory.out.empty
        result.out.contains(marker)
        result.bytes == new File(cwd, 'charset-output/application.yaml').bytes
        result.bytes == result.out.getBytes(java.nio.charset.StandardCharsets.UTF_8)
    }

    @Tag('documentary')
    @See('https://github.com/schelm-io/schelm/blob/main/modules/cli/README.md#render-output')
    @Issue('https://github.com/schelm-io/schelm/issues/152')
    def 'configured directory reports publication and explicit dash selects exact stdout at #flags'() {
        given:
        File descriptor = new File(checkout, 'schelm.yaml')
        String original = descriptor.getText('UTF-8')
        descriptor.setText(original + '  output: published-status\n', 'UTF-8')
        File base = new File(checkout, 'published-status')
        File directory = new File(base, 'test')
        List<String> render = flags + ['render', checkout.name, '-s', 'test']

        when:
        def published = invoke(render)

        then:
        published.code == 0
        published.out.empty
        base.list().toList() == ['test']
        directory.list().toList() == ['application.yaml']
        if (flags == ['-q']) assert published.err.empty
        else {
            def progress = published.err.readLines().findAll { it.contains('Rendering deployment ') || it.contains('Published ') }
            assert progress.size() == 2
            assert progress[0].endsWith('Rendering deployment acme-worker, stage test')
            assert progress[1].endsWith("Published 1 artifact to ${directory.toPath().toRealPath()}")
        }

        when:
        byte[] expected = new File(directory, 'application.yaml').bytes
        File retained = new File(directory, 'retained.txt')
        retained.text = 'configured output stays intact'
        def stdout = invoke(render + option)

        then:
        stdout.code == 0
        stdout.bytes == expected
        !stdout.err.contains('Rendering deployment ')
        !stdout.err.contains('Published ')
        if (flags == ['-q']) assert stdout.err.empty
        retained.text == 'configured output stays intact'
        !new File(cwd, '-').exists()
        !new File(checkout, '-').exists()

        cleanup:
        descriptor.setText(original, 'UTF-8')
        base.deleteDir()

        where:
        flags  | option
        []     | ['--output', '-']
        ['-v'] | ['-o', '-']
        ['-q'] | ['--output=-']
    }

    def 'an explicit output directory replaces the configured selection without appending a stage'() {
        given:
        File descriptor = new File(checkout, 'schelm.yaml')
        String original = descriptor.getText('UTF-8')
        descriptor.setText(original + '  output: configured-output\n', 'UTF-8')
        File override = new File(cwd, 'explicit-output')

        when:
        def result = invoke(['render', checkout.name, '-s', 'test', '-o', override.name])

        then:
        result.code == 0
        result.out.empty
        override.list().toList() == ['application.yaml']
        result.err.readLines().contains("INFO Published 1 artifact to ${override.toPath().toRealPath()}".toString())
        !new File(checkout, 'configured-output').exists()

        cleanup:
        descriptor.setText(original, 'UTF-8')
        override.deleteDir()
    }

    @Requires({ os.linux || os.macOs })
    def 'publication displays a single status line for a path containing line separators'() {
        given:
        File directory = new File(cwd, 'rendered\non\u2028disk\u2029here')
        def display = cwd.toPath().toRealPath().resolve('rendered?on?disk?here')

        when:
        def result = invoke(['render', checkout.name, '-s', 'test', '-o', directory.name])

        then:
        result.code == 0
        result.out.empty
        new File(directory, 'application.yaml').text.startsWith('---\n')
        result.err.readLines() == [
                'INFO Rendering deployment acme-worker, stage test',
                "INFO Published 1 artifact to $display".toString()]

        cleanup:
        directory.deleteDir()
    }

    def 'process promotion failure is OS 20 with old backup retained and destination absent'() {
        given:
        File directory = new File(cwd, 'promotion failure')
        directory.mkdir()
        new File(directory, 'old.txt').text = 'previous complete output'
        String classpath = [System.getProperty('schelm.cli.jar'),
                PublicationFailureLauncher.protectionDomain.codeSource.location.toURI().getPath(),
                io.schelm.artifact.FailingDirectoryPublisher.protectionDomain.codeSource.location.toURI().getPath()].join(File.pathSeparator)

        when:
        def result = invoke(['render', checkout.name, '-s', 'test', '-o', directory.name], [:],
                ['-cp', classpath, PublicationFailureLauncher.name, '2'])

        then:
        result.code == 20
        result.out.empty
        result.err.contains('destination may be absent')
        !result.err.contains('Published ')
        !result.err.contains('injected rename step 2')
        !result.err.contains('SECRET_PUBLICATION_SENTINEL')
        !directory.exists()
        new File(cwd, '.promotion failure.schelm-backup/old.txt').text == 'previous complete output'
        new File(cwd, '.promotion failure.schelm-staging/application.yaml').text.startsWith('---\n')
    }

    def 'final JAR backup cleanup failure is OS 21 with complete new output already committed'() {
        given:
        File directory = new File(cwd, 'cleanup failure SECRET_PUBLICATION_SENTINEL')
        directory.mkdir()
        new File(directory, 'old.txt').text = 'previous complete output'
        def permissions = java.nio.file.attribute.PosixFilePermissions.fromString('r-x------')
        Files.setPosixFilePermissions(directory.toPath(), permissions)

        when:
        def result = invoke(['render', checkout.name, '-s', 'test', '-o', directory.name])

        then:
        result.code == 21
        result.out.empty
        result.err.contains('new destination is complete; backup remains')
        !result.err.contains('Published ')
        !result.err.contains('SECRET_PUBLICATION_SENTINEL')
        new File(directory, 'application.yaml').text.startsWith('---\n')
        !new File(directory, 'old.txt').exists()
        !new File(cwd, '.cleanup failure SECRET_PUBLICATION_SENTINEL.schelm-staging').exists()
        new File(cwd, '.cleanup failure SECRET_PUBLICATION_SENTINEL.schelm-backup/old.txt').text == 'previous complete output'

        cleanup:
        def writable = java.nio.file.attribute.PosixFilePermissions.fromString('rwx------')
        for (File selected : [directory, new File(cwd, '.cleanup failure SECRET_PUBLICATION_SENTINEL.schelm-backup')])
            if (selected.exists()) Files.setPosixFilePermissions(selected.toPath(), writable)
    }

    def 'evaluated Model logging uses actual JUL and SLF4J routing at #flags'() {
        given:
        File model = new File(checkout, 'models/test.environment.groovy')
        String original = model.getText('UTF-8')
        new File(cwd, 'jul.properties').text = 'handlers=java.util.logging.ConsoleHandler\n.level=ALL\nexample.package.inputs.handlers=java.util.logging.ConsoleHandler\nexample.package.inputs.level=SEVERE\n'
        model.setText("""
java.util.logging.Logger.getLogger('example.package.inputs').info('JUL input validation completed')
java.util.logging.Logger.getLogger('example.package.inputs').severe('JUL observable error event')
org.slf4j.LoggerFactory.getLogger('example.package.inputs').debug('Selected {} render targets', 42)
org.slf4j.LoggerFactory.getLogger('example.package.inputs').trace('Renderer context prepared', new IllegalStateException('SECRET_THROWABLE_SENTINEL'))
org.slf4j.LoggerFactory.getLogger('org.hibernate.validator.probe').info('VALIDATOR_INTERNAL_INFO')
org.slf4j.LoggerFactory.getLogger('org.hibernate.validator.probe').debug('VALIDATOR_INTERNAL_DEBUG')
org.slf4j.LoggerFactory.getLogger('org.hibernate.validator.probe').trace('VALIDATOR_INTERNAL_TRACE')
org.slf4j.LoggerFactory.getLogger('org.hibernate.validator.probe').warn('Validator warning retained')
org.slf4j.LoggerFactory.getLogger('org.jboss.logging').debug('PROVIDER_BOOTSTRAP_DEBUG')
org.slf4j.LoggerFactory.getLogger('org.jboss.logging').error('Provider error retained')
""" + original, 'UTF-8')

        when:
        def result = invoke(flags + ['render', checkout.name, '-s', 'test'], [:],
                ['-jar', System.getProperty('schelm.cli.jar')],
                ['-Dorg.jboss.logging.provider=jdk', '-Djava.util.logging.config.file=' + new File(cwd, 'jul.properties').path])

        then:
        result.code == 0
        result.out.startsWith('---\n')
        !result.out.contains('JUL input')
        !result.err.contains('SECRET_THROWABLE_SENTINEL')
        !result.err.contains('HV000001')
        !result.err.contains('VALIDATOR_INTERNAL_')
        !result.err.contains('Logging Provider:')
        !result.err.contains('PROVIDER_BOOTSTRAP_DEBUG')
        result.err.contains('Validator warning retained') == (flags != ['-q'])
        result.err.count('Provider error retained') == 1
        result.err.contains('JUL input validation completed') == (flags != ['-q'])
        result.err.contains('Selected 42 render targets') == (flags in [['-v'], ['-vv']])
        result.err.contains('Renderer context prepared') == (flags == ['-vv'])
        result.err.count('JUL observable error event') == 1
        if (flags == ['-q']) assert result.err.readLines() == ['ERROR JUL observable error event', 'ERROR Provider error retained']
        if (flags in [['-v'], ['-vv']]) {
            assert (result.err =~ /(?m)^INFO example.package.inputs - JUL input validation completed$/).find()
            assert (result.err =~ /(?m)^ERROR example.package.inputs - JUL observable error event$/).find()
            assert (result.err =~ /(?m)^DEBUG .+RenderRuntime - Rendering selected Package and Models$/).find()
        } else if (flags.empty) {
            assert result.err.contains('INFO JUL input validation completed\n')
            assert !result.err.contains('example.package.inputs')
        }
        (result.err =~ /(?m)^TRACE .+RenderRuntime - Selected application Model completed$/).find() == (flags == ['-vv'])

        cleanup:
        model.setText(original, 'UTF-8')

        where:
        flags << [[], ['-v'], ['-vv'], ['-q']]
    }

    def 'actual Model #kind failure uses ordinary summaries or deliberately enabled full traces at #flags'() {
        given:
        File model = new File(checkout, 'models/test.environment.groovy')
        String original = model.getText('UTF-8')
        model.setText("throw new $kind('SECRET_FAILURE_SENTINEL')\n" + original, 'UTF-8')

        when:
        def result = invoke(flags + ['render', checkout.name, '-s', 'test'])

        then:
        result.code == 5
        result.out.empty
        result.err.contains('ENVIRONMENT_MODEL')
        result.err.count('schelm: Cannot complete') == 1
        result.err.contains('SECRET_FAILURE_SENTINEL') == technical
        result.err.contains('\tat ') == technical
        result.err.contains('Caused by') == technical
        result.err.contains('at io.schelm.runtime.RenderRuntime') == technical

        cleanup:
        model.setText(original, 'UTF-8')

        where:
        [flags, kind] << [[[], ['-v'], ['-vv'], ['-q'], ['-st'], ['-q', '-st']], ['IllegalStateException', 'LinkageError']].combinations()
        technical = flags.any { it in ['-v', '-vv', '-st'] }
    }

    def 'actual late Script failure preserves original detail only in enabled full diagnostics at #flags'() {
        given:
        if (scriptCheckout == null) {
            scriptCheckout = new File(cwd, 'script checkout')
            File source = new File(System.getProperty('schelm.cli.fixtures'), 'order')
            ['schelm.yaml', 'schelm-repo.yaml', 'ops.schelm.yaml', 'models', 'packages'].each { name ->
                Files.walk(new File(source, name).toPath()).withCloseable { paths -> paths.forEach { path ->
                    def destination = scriptCheckout.toPath().resolve(source.toPath().relativize(path))
                    if (Files.isDirectory(path)) Files.createDirectories(destination)
                    else { Files.createDirectories(destination.parent); Files.copy(path, destination) }
                } }
            }
            assert invoke(['resolve', scriptCheckout.name, '-s', 'test']).code == 0
        }
        File descriptor = new File(scriptCheckout, 'schelm.yaml')
        String original = descriptor.getText('UTF-8')
        File inputs = new File(scriptCheckout, 'inputs')
        inputs.mkdirs()
        new java.util.zip.ZipFile(new File(scriptCheckout, 'packages/order-package-0.1.0-SNAPSHOT.zip')).withCloseable { product ->
            product.entries().toList().findAll { !it.directory && it.name.startsWith('render/') }.each { entry ->
                File file = new File(inputs, entry.name.substring('render/'.length()))
                file.parentFile.mkdirs()
                file.bytes = product.getInputStream(entry).withCloseable { it.bytes }
                if (file.name.endsWith('.render.groovy')) file.append("\nthrow new IllegalStateException('SECRET_SCRIPT_SENTINEL')\n", 'UTF-8')
            }
        }
        descriptor.setText(original + '  inputs: inputs\n', 'UTF-8')

        when:
        def result = invoke(flags + ['render', scriptCheckout.name, '-s', 'test'])

        then:
        result.code == 9
        result.out.empty
        result.err.contains('RENDERING')
        result.err.contains('phase=SCRIPT')
        def technical = flags.any { it in ['-v', '-vv', '-st'] }
        result.err.contains('SECRET_SCRIPT_SENTINEL') == technical
        result.err.contains(inputs.absolutePath) == technical
        result.err.contains('\tat ') == technical
        result.err.contains('Rendering application package') == (flags in [['-v'], ['-vv']])

        cleanup:
        descriptor.setText(original, 'UTF-8')
        inputs.deleteDir()

        where:
        flags << [[], ['-v'], ['-vv'], ['-q'], ['-st'], ['-q', '-st']]
    }

    def 'actual Picocli stacktrace placement #before #after produces standard JVM technical detail #technical'() {
        given:
        String classpath = [System.getProperty('schelm.cli.jar'),
                DiagnosticFailureLauncher.protectionDomain.codeSource.location.toURI().getPath()].join(File.pathSeparator)

        when:
        def result = invoke(before + ['resolve', checkout.name, '-s', 'test'] + after, [:], ['-cp', classpath, DiagnosticFailureLauncher.name])

        then:
        result.code == 1
        result.out.empty
        result.err.count('schelm: Unexpected operation failure') == 1
        result.err.contains('SECRET_OUTER_SENTINEL') == technical
        result.err.contains('SECRET_CAUSE_SENTINEL') == technical
        result.err.contains('SECRET_SUPPRESSED_SENTINEL') == technical
        result.err.contains('\tat ') == technical
        result.err.contains('java.lang.IllegalStateException') == technical
        result.err.contains('java.lang.String.substring(SECRET_GENERATED_SOURCE:42)') == technical
        result.err.contains('Caused by') == technical
        result.err.contains('Suppressed') == technical
        result.err.contains('java.io.IOException') == technical
        result.err.contains('SECRET_SCRIPT_CLASS.SECRET_METHOD(SECRET_FILE:7)') == technical

        where:
        before                    | after                   | technical
        []                        | []                      | false
        ['-q']                    | []                      | false
        ['-v']                    | []                      | true
        []                        | ['-vv']                 | true
        ['--stacktrace']          | []                      | true
        []                        | ['--stacktrace']        | true
        ['-st']                   | []                      | true
        []                        | ['-st']                 | true
        ['-q']                    | ['-st']                 | true
        ['-st']                   | ['-q']                  | true
        ['-st', '-vv']            | []                      | true
        ['-v']                    | ['-v', '-st']           | true
    }

    def 'root-only diagnostic request #flags shows controlled missing-command detail'() {
        when:
        def result = invoke(flags)

        then:
        result.code == 2
        result.out.empty
        result.err.contains('Select resolve, render, schemas, promote or ops')
        result.err.contains('\tat ')
        result.err.contains('KlumCli$InputFailure')
        !result.err.contains('SECRET_')

        where:
        flags << [['-st'], ['-v'], ['-vv'], ['-q', '-st']]
    }

    def 'explicit technical parser errors preserve status 2 and the original parser details'() {
        when:
        def result = invoke(['-st', 'resolve', checkout.name, '--SECRET_UNKNOWN_ARGUMENT'])

        then:
        result.code == 2
        result.out.empty
        result.err.contains('Invalid command arguments')
        result.err.contains('\tat ')
        result.err.contains('picocli.CommandLine$UnmatchedArgumentException')
        result.err.contains('SECRET_UNKNOWN_ARGUMENT')
    }

    def 'invalid completed Model names its declared constraint member without logging Model values at #flags'() {
        given:
        File model = new File(checkout, 'models/application.acme-worker-application.yaml')
        String original = model.getText('UTF-8')
        model.setText(original.replace("version: '0.1.0'", "version: 'SECRET_MODEL_VALUE_SENTINEL'")
                .replace('  replicas: 1', '  resourceClass: LOW'), 'UTF-8')

        when:
        def result = invoke(flags + ['render', checkout.name, '-s', 'test'])

        then:
        result.code == 5
        result.out.empty
        result.err.contains('APPLICATION_MODEL')
        result.err.contains('#replicas')
        result.err.contains('value must be set')
        !result.err.contains('SECRET_MODEL_VALUE_SENTINEL')
        result.err.contains('\tat ') == (flags == ['-vv'])

        cleanup:
        model.setText(original, 'UTF-8')

        where:
        flags << [[], ['-vv']]
    }

    def 'descriptor input diagnostics retain actionable fields without sensitive values at #flags'() {
        given:
        File descriptor = new File(checkout, 'schelm.yaml')
        String original = descriptor.getText('UTF-8')
        descriptor.setText(original.replaceFirst('version: 0.1.0-SNAPSHOT', 'version: [SECRET_INPUT_SENTINEL]'), 'UTF-8')

        when:
        def result = invoke(flags + ['resolve', checkout.name, '-s', 'test'])

        then:
        result.code == 3
        result.out.empty
        result.err.contains('applicationPackage.version')
        result.err.contains('must be text')
        result.err.readLines().find { it.startsWith('schelm:') }.contains('SECRET_INPUT_SENTINEL') == false
        if (flags.empty) assert !result.err.contains('SECRET_INPUT_SENTINEL')
        result.err.contains('\tat ') == (flags == ['-vv'])

        cleanup:
        descriptor.setText(original, 'UTF-8')

        where:
        flags << [[], ['-vv']]
    }

    def 'competing #resource fails before provider construction even for help'() {
        given:
        File extra = new File(cwd, 'competing-' + resource.hashCode() + '.jar')
        new java.util.jar.JarOutputStream(new FileOutputStream(extra)).withCloseable { jar ->
            jar.putNextEntry(new java.util.jar.JarEntry(resource))
            jar.write('SECRET_PROVIDER_SENTINEL\n'.getBytes('UTF-8'))
            jar.closeEntry()
        }

        when:
        def result = invoke(['--help'], [:], ['-cp', extra.path + File.pathSeparator + System.getProperty('schelm.cli.jar'), SchelmCli.name])

        then:
        result.code == 1
        result.out.empty
        result.err == 'schelm: Cannot initialize executable logging; check the executable classpath\n'
        !result.err.contains('SECRET_PROVIDER_SENTINEL')

        where:
        resource << ['META-INF/services/org.slf4j.spi.SLF4JServiceProvider',
                     'META-INF/services/ch.qos.logback.classic.spi.Configurator',
                     'org/slf4j/impl/StaticLoggerBinder.class']
    }

    private Map invoke(List<String> args, Map<String, String> env = [:],
                       List<String> entry = ['-jar', System.getProperty('schelm.cli.jar')], List<String> jvm = []) {
        File stdout = File.createTempFile('stdout-', '.txt', cwd)
        File stderr = File.createTempFile('stderr-', '.txt', cwd)
        def builder = new ProcessBuilder([System.getProperty('schelm.cli.java')] + jvm + entry + args)
                .directory(cwd).redirectOutput(stdout).redirectError(stderr)
        builder.environment().keySet().removeIf { it.startsWith('SCHELM_') }
        builder.environment().putAll(env)
        def process = builder.start()
        process.outputStream.close()
        try {
            assert process.waitFor(35, TimeUnit.SECONDS): 'packaged CLI exceeded deadline'
            [code: process.exitValue(), out: stdout.getText('UTF-8'), bytes: stdout.bytes, err: stderr.getText('UTF-8')]
        } finally {
            if (process.alive) process.destroyForcibly()
        }
    }
}
