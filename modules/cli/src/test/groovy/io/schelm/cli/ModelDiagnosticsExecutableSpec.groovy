// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli

import groovy.yaml.YamlBuilder
import groovy.yaml.YamlSlurper
import spock.lang.Issue
import spock.lang.See
import spock.lang.Specification
import spock.lang.Tag
import spock.lang.Shared
import spock.lang.Execution
import org.spockframework.runtime.model.parallel.ExecutionMode
import spock.lang.TempDir
import java.nio.file.*
import java.util.concurrent.TimeUnit
import java.util.zip.*

/** Newly authored Supplier schema and Model, executed by java -jar with no ambient diagnostic fallback. */
@Execution(ExecutionMode.SAME_THREAD)
class ModelDiagnosticsExecutableSpec extends Specification {
    @TempDir Path temporary
    @Shared @TempDir Path fixtureRoot
    @Shared Path checkout
    @Shared Path seedOutput
    @Shared String descriptorTemplate
    byte[] previousOutput

    void setupSpec() {
        checkout = Files.createDirectory(fixtureRoot.resolve('checkout'))
        Path source = Path.of(System.getProperty('schelm.cli.fixtures'), 'sync-service')
        Files.walk(source).withCloseable { paths -> paths.forEach { path ->
            Path copy = checkout.resolve(source.relativize(path))
            if (Files.isDirectory(path)) Files.createDirectories(copy)
            else Files.copy(path, copy)
        } }
        Path product = checkout.resolve('packages/sync-service-package-0.1.0-SNAPSHOT.zip')
        Map<String, byte[]> entries = [:]
        new ZipFile(product.toFile()).withCloseable { archive ->
            archive.entries().toList().findAll { !it.directory }.each { entry ->
                entries[entry.name] = archive.getInputStream(entry).bytes
            }
        }
        Map descriptor = new YamlSlurper().parseText(new String(entries['package.yaml'], 'UTF-8'))
        entries['lib/diagnostic-fixtures.jar'] = new File(System.getProperty('schelm.cli.diagnosticFixtures')).bytes
        descriptor.jars.add('lib/diagnostic-fixtures.jar')
        descriptor.roots.application = [type: 'example.diagnostics.DiagnosticApplication', jar: 'lib/diagnostic-fixtures.jar']
        descriptor.preparation = [mode: 'joint', type: 'example.diagnostics.DiagnosticPreparation', jar: 'lib/diagnostic-fixtures.jar']
        descriptor.scripts.entries = ['diagnostic.render.groovy']
        descriptor.scripts.helpers = []
        entries.keySet().removeIf { it.startsWith('render/') }
        entries['render/diagnostic.render.groovy'] = '''import io.schelm.manifests.kubernetes.configuration.ConfigMap
new File(System.getProperty('user.dir'), 'diagnostic-render.marker').text = 'ran'
render(ConfigMap) {
    metadata { name 'neutral-diagnostics' }
    data([status: 'complete'])
}
'''.getBytes('UTF-8')
        def yaml = new YamlBuilder(); yaml.call(descriptor)
        entries['package.yaml'] = yaml.toString().getBytes('UTF-8')
        new ZipOutputStream(Files.newOutputStream(product)).withCloseable { zip ->
            entries.each { name, bytes -> zip.putNextEntry(new ZipEntry(name)); zip.write(bytes); zip.closeEntry() }
        }
        Files.delete(checkout.resolve('locks/test/deployments/neutral-sync-service.lock'))
        descriptorTemplate = Files.readString(checkout.resolve('schelm.yaml'))
        model(validModel())
        def resolved = invokeAt(fixtureRoot, ['resolve', checkout.toString()])
        assert resolved.status == 0 : resolved.err
        assert resolved.out.empty
        seedOutput = fixtureRoot.resolve('complete-output')
        def rendered = invokeAt(fixtureRoot, ['render', checkout.toString(), '-s', 'test', '-o', seedOutput.toString()])
        assert rendered.status == 0 : rendered.err
        assert rendered.out.empty
        assert Files.readString(seedOutput.resolve('application.yaml')).contains('neutral-diagnostics')
    }

    void model(String body, String extension = 'yaml') {
        Files.writeString(checkout.resolve('models/application.' + extension), body)
        Path descriptor = checkout.resolve('schelm.yaml')
        Files.writeString(descriptor, descriptorTemplate.replace('models/application.yaml', 'models/application.' + extension))
        Files.deleteIfExists(checkout.resolve('models/application.' + (extension == 'yaml' ? 'groovy' : 'yaml')))
    }

    def 'joint preparation without exports fails before the consumer body even when nothing reads the view'() {
        given:
        Path output = completeOutput()
        model(validModel().replace("'neutral'", "'incompatible'"))
        Path marker = temporary.resolve('diagnostic-render.marker')

        when:
        def result = invoke(['render', checkout.toString(), '-s', 'test', '-o', output.toString()])

        then:
        result.status == 5
        result.err.contains('JOINT_PREPARATION')
        result.err.contains('Application source for Joint Preparation')
        result.err.contains('Environment source for Joint Preparation')
        !Files.exists(marker)
        Files.readAllBytes(output.resolve('application.yaml')) == previousOutput

        when:
        model(validModel())
        def accepted = invoke(['render', checkout.toString(), '-s', 'test', '-o', output.toString()])

        then:
        accepted.status == 0
        Files.readString(marker) == 'ran'
    }

    @Tag('documentary')
    @See('https://github.com/schelm-io/schelm/blob/main/modules/cli/README.md#prepared-value-admission')
    @Issue('https://github.com/schelm-io/schelm/issues/112')
    def 'ordinary CLI identifies invalid prepared provisions without exposing supplied values'() {
        given:
        Path output = completeOutput()
        model(validModel().replace("'neutral'", "'${version}'"))
        Path marker = temporary.resolve('diagnostic-render.marker')

        when:
        def result = invoke(flags + ['render', checkout.toString(), '-s', 'test', '-o', output.toString()])

        then:
        result.status == 5
        result.out.empty
        result.err.contains('JOINT_PREPARATION')
        result.err.contains('Application source for Joint Preparation')
        result.err.contains('Environment source for Joint Preparation')
        result.err.contains("prepared provision ${reason}")
        result.err.contains("Package='sync-service'")
        result.err.contains("preparer='example.diagnostics.DiagnosticPreparation'")
        result.err.contains("key='${key}'")
        result.err.contains("contract='${contract}'")
        result.err.contains("relationship='${relationship}")
        !result.err.contains('SECRET_')
        !result.err.contains('TRUNCATED_IDENTIFIER')
        !result.err.contains('\u202e')  // No raw bidi control.
        if (reason == 'DUPLICATE_KEY') {
            assert result.err.contains("conflicting provision key='type/java.lang.String'; contract='java.lang.String'; relationship='example.diagnostics.DuplicateProvisions#first'")
        } else {
            assert !result.err.contains('conflicting provision')
        }
        !result.err.contains('\tat ')
        !Files.exists(marker)
        Files.readAllBytes(output.resolve('application.yaml')) == previousOutput

        where:
        version                  | reason               | key                     | contract           | relationship                                             | flags
        'duplicate-provision'    | 'DUPLICATE_KEY'      | 'type/java.lang.String' | 'java.lang.String' | 'example.diagnostics.DuplicateProvisions#second'         | []
        'incompatible-provision' | 'INCOMPATIBLE_VALUE' | 'example/invalid'        | 'java.lang.Number' | 'invalid\\u000a\\u202e'                                   | ['-q']
    }

    def 'ordinary CLI keeps arbitrary preparer failure messages private'() {
        given:
        Path output = completeOutput()
        model(validModel().replace("'neutral'", "'provider-exception'"))

        when:
        def result = invoke(['render', checkout.toString(), '-s', 'test', '-o', output.toString()])

        then:
        result.status == 5
        result.out.empty
        result.err.contains('JOINT_PREPARATION')
        !result.err.contains('prepared provision')
        !result.err.contains('SECRET_PROVIDER_EXCEPTION')
        !Files.exists(temporary.resolve('diagnostic-render.marker'))
        Files.readAllBytes(output.resolve('application.yaml')) == previousOutput
    }

    def 'nested converted value #kind has bounded diagnostics and preserves output at #flags'() {
        given:
        Path output = completeOutput()
        model('''version: 'SECRET_MODEL_CANARY'
supplier:
  workers:
    - label: neutral
''' + value)

        when:
        def result = invoke(flags + ['render', checkout.toString(), '-s', 'test', '-o', output.toString()])

        then:
        result.status == 5
        result.out.empty
        result.err.contains('schelm: Cannot complete APPLICATION_MODEL; check the selected Package and Model source role')
        if (kind == 'missing') {
            assert result.err.contains('#orphanCleanupCron (declared by example.diagnostics.WorkerBase)')
            assert result.err.contains('value must be set')
            assert result.err.contains('example.diagnostics.Worker')
        }
        if (kind == 'invalid') {
            assert result.err.contains('converter example.diagnostics.CronSchedule.from()')
            assert result.err.contains('Expected five cron fields: INVALID_CRON_INPUT')
            assert result.err.contains('Model member metadata unavailable')
        }
        if (!technicalMode(flags)) assert !result.err.contains('SECRET_')
        result.err.contains('\tat ') == technicalMode(flags)
        Files.readAllBytes(output.resolve('application.yaml')) == previousOutput
        if (technicalMode(flags)) assert result.err.contains(kind == 'missing' ? "Field 'orphanCleanupCron' must be set" : 'Expected five cron fields: INVALID_CRON_INPUT')

        where:
        [kind, value, flags] << [['missing', ''], ['invalid', '      orphanCleanupCron: INVALID_CRON_INPUT\n']].collectMany { pair ->
            [[], ['-q'], ['-st'], ['-v'], ['-vv']].collect { pair + [it] }
        }
    }

    def 'Groovy converted value #kind preserves output and technical causes at #flags'() {
        given:
        Path output = completeOutput()
        model('''import groovy.transform.BaseScript
@BaseScript DelegatingScript modelScript
    version 'SECRET_MODEL_CANARY'
    supplier {
        workers {
            worker {
''' + value + '''
            }
        }
    }
''', 'groovy')

        when:
        def result = invoke(flags + ['render', checkout.toString(), '-s', 'test', '-o', output.toString()])

        then:
        result.status == 5
        result.out.empty
        if (kind == 'missing') {
            assert result.err.contains('#orphanCleanupCron (declared by example.diagnostics.WorkerBase)')
            assert result.err.contains('value must be set')
        }
        if (kind == 'invalid') {
            assert result.err.contains('converter example.diagnostics.CronSchedule.from()')
            assert result.err.contains('Expected five cron fields: INVALID_CRON_INPUT')
            assert result.err.contains('Model member metadata unavailable')
        }
        if (!technicalMode(flags)) assert !result.err.contains('SECRET_')
        result.err.contains('\tat ') == technicalMode(flags)
        Files.readAllBytes(output.resolve('application.yaml')) == previousOutput
        if (technicalMode(flags)) assert result.err.contains(kind == 'missing' ? "Field 'orphanCleanupCron' must be set" : 'Expected five cron fields: INVALID_CRON_INPUT')

        where:
        [kind, value, flags] << [['missing', ''], ['invalid', "orphanCleanupCron 'INVALID_CRON_INPUT'"]].collectMany { pair ->
            [[], ['-q'], ['-st'], ['-v'], ['-vv']].collect { pair + [it] }
        }
    }

    def 'nested #kind identifies declaration/rule without arbitrary messages at #flags'() {
        given:
        Path output = completeOutput()
        model("version: 'SECRET_MODEL_CANARY'\nsupplier:\n  workers:\n    - orphanCleanupCron: '0 0 * * *'\n" + value)

        when:
        def result = invoke(flags + ['render', checkout.toString(), '-s', 'test', '-o', output.toString()])

        then:
        result.status == 5
        result.out.empty
        Files.readAllBytes(output.resolve('application.yaml')) == previousOutput
        result.err.contains('example.diagnostics.Supplier#workers[*]')
        result.err.contains(member)
        result.err.contains(advice)
        if (!technicalMode(flags)) {
            assert !result.err.contains('SECRET_')
            assert !result.err.contains('\tat ')
        }
        if (kind == 'bounded literal' && !technicalMode(flags)) {
            assert result.err.contains('\\u000a\\u001b[31m\\u202e')
            assert !result.err.contains('\u001b')
            assert !result.err.contains('\u202e')
            assert result.err.contains('[truncated]')
            assert result.err.length() < 2500
        }

        where:
        [kind, value, member, advice, flags] << [
            ['nonblank', "      label: ' '\n", '#label', 'must not be blank'],
            ['custom Bean', "      token: SECRET_INPUT_CANARY\n", '#token', 'review the declared constraint'],
            ['literal Bean rule', "      literalRule: wrong\n", '#literalRule', 'literalRule must equal safe'],
            ['custom rule', "      parallelism: -1\n", '#parallelism', 'parallelism must be positive'],
            ['cross-field rule', "      minimum: 3\n      maximum: 1\n", 'method rangeIsOrdered()', 'finding at declared method'],
            ['bounded literal', "      boundedRule: -1\n", '#boundedRule', 'bounded rule']
        ].collectMany { row -> [[], ['-q'], ['-st'], ['-v'], ['-vv']].collect { row + [it] } }
    }

    def 'keyed collection diagnostics omit input-derived keys and identify the inherited member'() {
        given:
        Path output = completeOutput()
        model('''version: neutral
supplier:
  keyedWorkers:
    "SECRET_MAP_KEY\\nINJECTED\\u001b\\u202e": {}
''')
        String key = new YamlSlurper().parseText(Files.readString(checkout.resolve('models/application.yaml')))
                .supplier.keyedWorkers.keySet().first()
        assert key.contains('\n') && key.contains('\u001b') && key.contains('\u202e')

        when:
        def result = invoke(['render', checkout.toString(), '-s', 'test', '-o', output.toString()])

        then:
        result.status == 5
        result.out.empty
        result.err.contains('Supplier#keyedWorkers[*]')
        result.err.contains('KeyedWorker')
        result.err.contains('#orphanCleanupCron')
        result.err.contains('value must be set')
        !result.err.contains('SECRET_')
        !result.err.contains('INJECTED')
        Files.readAllBytes(output.resolve('application.yaml')) == previousOutput
    }

    def 'unexpected converter and arbitrary Script failures retain safe fallbacks at #flags'() {
        given:
        Path output = completeOutput()
        if (kind == 'converter')
            model("version: neutral\nsupplier:\n  workers:\n    - orphanCleanupCron: broken-runtime\n")
        else
            model("throw new IllegalArgumentException('SECRET_SCRIPT_VALUE')", 'groovy')

        when:
        def result = invoke(flags + ['render', checkout.toString(), '-s', 'test', '-o', output.toString()])

        then:
        result.status == 5
        result.out.empty
        result.err.contains('APPLICATION_MODEL')
        result.err.contains('SECRET_') == technicalMode(flags)
        result.err.contains('\tat ') == technicalMode(flags)
        !result.err.readLines().findAll { it.startsWith('schelm:') }.join('\n').contains('SECRET_')
        Files.readAllBytes(output.resolve('application.yaml')) == previousOutput

        where:
        [kind, flags] << [['converter', 'script'], [[], ['-st']]].combinations()
    }

    def 'authored converter reasons escape controls and bound rejected input'() {
        given:
        Path output = completeOutput()
        model('''version: neutral
supplier:
  workers:
    - orphanCleanupCron: "invalid\\n\\u001b\\u202e''' + ('x' * 1000) + '"\n')

        when:
        def result = invoke(['render', checkout.toString(), '-s', 'test', '-o', output.toString()])

        then:
        result.status == 5
        result.out.empty
        result.err.contains('converter example.diagnostics.CronSchedule.from()')
        result.err.contains('invalid\\u000a\\u001b\\u202e')
        result.err.contains('[truncated]')
        !result.err.contains('\u001b')
        !result.err.contains('\u202e')
        result.err.length() < 2500
        Files.readAllBytes(output.resolve('application.yaml')) == previousOutput
    }

    def 'authored converter admission handles #kind at #flags'() {
        given:
        Path output = completeOutput()
        model("version: neutral\nsupplier:\n  workers:\n    - orphanCleanupCron: '0 0 * * *'\n      " + field + ": invalid\n")

        when:
        def result = invoke(flags + ['render', checkout.toString(), '-s', 'test', '-o', output.toString()])

        then:
        result.status == 5
        result.out.empty
        Files.readAllBytes(output.resolve('application.yaml')) == previousOutput
        if (advice != null) {
            assert result.err.contains('converter example.diagnostics.' + converter)
            assert result.err.contains(advice)
            assert result.err.contains('Model member metadata unavailable')
        } else {
            assert result.err.contains('SECRET_') == technicalMode(flags)
            assert !result.err.readLines().findAll { it.startsWith('schelm:') }.join('\n').contains('SECRET_')
        }

        where:
        [kind, field, converter, advice, flags] << [
            ['constructor without public call-site metadata', 'construction', null, null],
            ['marked factory', 'special', 'MarkedValue.decode()', 'marked value could not be decoded'],
            ['ambiguous overloads', 'ambiguous', null, null],
            ['convention-only factory', 'conventional', null, null]
        ].collectMany { row -> [[], ['-st']].collect { row + [it] } }
    }

    def 'direct Model factory invocation reports declaration origin without claiming a Builder route at #flags'() {
        given:
        Path output = completeOutput()
        model("import example.diagnostics.CronSchedule\nCronSchedule.from('DIRECT_FACTORY_INPUT')", 'groovy')

        when:
        def result = invoke(flags + ['render', checkout.toString(), '-s', 'test', '-o', output.toString()])

        then:
        result.status == 5
        result.out.empty
        result.err.contains('declared converter example.diagnostics.CronSchedule.from()')
        result.err.contains('Expected five cron fields: DIRECT_FACTORY_INPUT')
        result.err.contains('Model member metadata unavailable; invocation route unavailable')
        result.err.contains('java.lang.IllegalArgumentException: Expected five cron fields: DIRECT_FACTORY_INPUT') == technicalMode(flags)
        result.err.contains('\tat ') == technicalMode(flags)
        !result.err.readLines().findAll { it.startsWith('schelm:') }.join('\n').contains('#orphanCleanupCron')
        Files.readAllBytes(output.resolve('application.yaml')) == previousOutput

        where:
        flags << [[], ['-st']]
    }

    def 'an authored-looking factory in loose Model source cannot supply ordinary converter messages'() {
        given:
        Path output = completeOutput()
        model("class LooseValue { @com.blackbuild.klum.ast.Converter static LooseValue from(String value) { throw new IllegalArgumentException('SECRET_LOOSE_CONVERTER') } }\nLooseValue.from('invalid')", 'groovy')

        when:
        def result = invoke(['render', checkout.toString(), '-s', 'test', '-o', output.toString()])

        then:
        result.status == 5
        result.out.empty
        !result.err.contains('SECRET_')
        !result.err.contains('converter ')
        Files.readAllBytes(output.resolve('application.yaml')) == previousOutput
    }

    static boolean technicalMode(List<String> flags) { flags.any { it in ['-st', '-v', '-vv'] } }

    static String validModel() {
        "version: 'neutral'\nsupplier:\n  workers:\n    - orphanCleanupCron: '0 0 * * *'\n"
    }

    Path completeOutput() {
        model(validModel())
        Path output = temporary.resolve('output')
        Files.walk(seedOutput).withCloseable { paths -> paths.forEach { path ->
            Path copy = output.resolve(seedOutput.relativize(path))
            if (Files.isDirectory(path)) Files.createDirectories(copy)
            else Files.copy(path, copy)
        } }
        previousOutput = Files.readAllBytes(output.resolve('application.yaml'))
        assert previousOutput == Files.readAllBytes(seedOutput.resolve('application.yaml'))
        output
    }

    Map invoke(List<String> args) { invokeAt(temporary, args) }

    static Map invokeAt(Path workingDirectory, List<String> args) {
        Path out = workingDirectory.resolve('stdout'), err = workingDirectory.resolve('stderr')
        def builder = new ProcessBuilder(JourneyJava.command() + ['-jar', System.getProperty('schelm.cli.jar')] + args)
                .directory(workingDirectory.toFile()).redirectOutput(out.toFile()).redirectError(err.toFile())
        builder.environment().keySet().removeIf { it.startsWith('SCHELM_') }
        def process = builder.start()
        process.outputStream.close()
        try {
            assert process.waitFor(35, TimeUnit.SECONDS)
            [status: process.exitValue(), out: Files.readString(out), err: Files.readString(err)]
        } finally { if (process.alive) process.destroyForcibly() }
    }
}
