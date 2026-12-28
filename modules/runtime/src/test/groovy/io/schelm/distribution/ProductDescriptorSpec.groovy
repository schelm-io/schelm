// SPDX-License-Identifier: Apache-2.0
package io.schelm.distribution

import com.blackbuild.klum.ast.yaml.KlumYamlException
import groovy.json.JsonOutput
import spock.lang.Specification
import spock.lang.TempDir

import java.nio.file.Files
import java.nio.file.Path

class ProductDescriptorSpec extends Specification {
    @TempDir Path temporary

    static Map contract() {
        [format: '1', representation: 'compiled', runtime: '1', kind: 'application', preparation: [mode: 'trivial'], id: 'example', version: '1',
         jars: ['lib/schema.jar', 'lib/renderer.jar'],
         roots: [application: [type: 'not.loaded.Application', jar: 'lib/schema.jar', schemas: []]],
         renderer: [script: [bundle: 'application.yaml']],
         targets: [[jar: 'lib/schema.jar', types: ['not.loaded.SecondTarget', 'not.loaded.FirstTarget']]],
         scripts: [directory: 'render', entries: ['20-second.render.groovy', '10-first.render.groovy'],
                   helpers: ['Second.groovy', 'First.groovy']]]
    }
    static ProductDescriptor read(String text) { ProductDescriptor.read(text.getBytes('UTF-8'), 'untrusted-package') }

    def 'declared inputs retain exact owner, schema and Boolean requiredness across descriptor serialization'() {
        given:
        Map input = contract() + [inputs:[topicCatalog:[type:'example.TopicCatalog', jar:'lib/schema.jar',
            schemas:['example.TopicCatalog.schema.json'], required:required]]]
        when:
        def descriptor = ProductDescriptor.fromStruct(input, 'producer')
        def repeated = ProductDescriptor.read(descriptor.yaml(), 'consumer')
        then:
        repeated.toStruct() == input
        repeated.inputs().topicCatalog.required == required
        repeated.authoringDeclarations()*.type.contains('example.TopicCatalog')
        where:
        required << [true,false]
    }

    def 'invalid declared data contract fails before selected Package code: #problem'() {
        given:
        Map input = contract() + [inputs:[topicCatalog:[type:'example.TopicCatalog', jar:'lib/schema.jar',
            schemas:['example.TopicCatalog.schema.json'], required:true]]]
        mutate(input)
        when:
        ProductDescriptor.fromStruct(input, 'producer')
        then:
        thrown(IllegalArgumentException)
        where:
        problem | mutate
        'no requiredness' | { it.inputs.topicCatalog.remove('required') }
        'string requiredness' | { it.inputs.topicCatalog.required='false' }
        'missing defining member' | { it.inputs.topicCatalog.jar='lib/absent.jar' }
        'missing editor contract' | { it.inputs.topicCatalog.schemas=[] }
        'reserved environment' | { it.inputs.environment=it.inputs.remove('topicCatalog') }
        'attachment path' | { it.inputs['nested.catalog']=it.inputs.remove('topicCatalog') }
        'unknown adapter selector' | { it.inputs.topicCatalog.adapter='example.Adapter' }
        'operator input' | { it.kind='operator'; it.roots=[environment:it.roots.application]; it.remove('preparation'); it.remove('renderer'); it.remove('targets'); it.remove('scripts') }
    }

    def 'owned YAML rejection identifies the problem without echoing arbitrary #problem tokens'() {
        when:
        read(input)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message.contains('Invalid product descriptor in untrusted-package')
        failure.cause.message.contains(expected)
        !failure.message.contains('SECRET_')
        !failure.cause.message.contains('SECRET_')

        where:
        problem         | input                                                                  | expected
        'tag'           | 'value: !SECRET_CUSTOM_TAG value\n'                                     | 'Unsupported YAML tag'
        'duplicate key' | 'SECRET_UNKNOWN_KEY: first\nSECRET_UNKNOWN_KEY: second\n'                 | 'Duplicate YAML mapping key'
    }

    def 'fixed FromStruct construction keeps class names as strings and semantic sequence order across deterministic serialization'() {
        when:
        def descriptor = ProductDescriptor.fromStruct(contract(), 'java-callable construction')
        def bytes = descriptor.yaml()
        def repeated = ProductDescriptor.read(bytes, 'emitted package.yaml')

        then:
        descriptor.schema.roots.application.type == 'not.loaded.Application'
        repeated.toStruct() == contract()
        repeated.yaml() == bytes
        repeated.scriptEntries() == ['20-second.render.groovy', '10-first.render.groovy']
        repeated.scriptHelpers() == ['Second.groovy', 'First.groovy']
        repeated.targetOwners() == ['not.loaded.SecondTarget': 'lib/schema.jar', 'not.loaded.FirstTarget': 'lib/schema.jar']
    }

    static Map scriptContract() {
        def input = contract()
        input.renderer = [script: [:]]
        input
    }

    def 'Script mode has no fictitious class owner and one default or configured safe bundle'() {
        given:
        def input = scriptContract()
        if (bundle != null) input.renderer.script.bundle = bundle

        when:
        def selected = ProductDescriptor.fromStruct(input, 'Script Package')
        def repeated = ProductDescriptor.read(selected.yaml(), 'emitted Script Package')

        then:
        repeated.scriptRenderer()
        repeated.renderEntryPoint() == null
        repeated.roleJar('rendererJar') == null
        repeated.scriptBundle() == (bundle ?: 'application.yaml')
        !repeated.toStruct().targets[0].containsKey('scopes')

        where:
        bundle << [null, 'manifests/resources.yml']
    }

    def 'Script selection rejects ambiguous incomplete or unsafe policy: #problem'() {
        given:
        def input = scriptContract()
        mutation(input)

        when:
        ProductDescriptor.fromStruct(input, 'invalid Script Package')

        then:
        thrown(IllegalArgumentException)

        where:
        problem | mutation
        'mixed class' | { it.renderer.type = 'not.loaded.Renderer'; it.renderer.jar = 'lib/renderer.jar' }
        'native renderer with targets' | { it.renderer = [type: 'not.loaded.Renderer', jar: 'lib/renderer.jar'] }
        'missing targets' | { it.remove('targets') }
        'missing Scripts' | { it.remove('scripts') }
        'removed scope authority' | { it.targets[0].scopes = ['not.loaded.FirstTarget': 'namespaced'] }
        'absolute bundle' | { it.renderer.script.bundle = '/out.yaml' }
        'traversal bundle' | { it.renderer.script.bundle = '../out.yaml' }
        'case empty segment' | { it.renderer.script.bundle = 'a//out.yaml' }
        'blank bundle' | { it.renderer.script.bundle = ' ' }
        'non-YAML bundle' | { it.renderer.script.bundle = 'out.txt' }
    }

    def 'Java build-tool process bridge constructs and serializes through the same trusted contract'() {
        given:
        def source = temporary.resolve('input.json')
        def first = temporary.resolve('first/package.yaml')
        def second = temporary.resolve('second/package.yaml')
        Files.writeString(source, JsonOutput.toJson(contract()))

        when:
        PackageDescriptorWriter.main([source.toString(), first.toString()] as String[])
        PackageDescriptorWriter.main([source.toString(), second.toString()] as String[])

        then:
        Files.mismatch(first, second) == -1
        ProductDescriptor.read(Files.readAllBytes(first), first.toString()).toStruct() == contract()
    }

    def 'Applications require preparation mode and joint declarations require an exact defining member'() {
        given:
        def invalid = contract()
        invalid.remove('preparation')

        when:
        ProductDescriptor.fromStruct(invalid, 'absent preparation')

        then:
        thrown(IllegalArgumentException)

        when:
        ProductDescriptor.fromStruct(contract() + [preparation: [mode: 'joint', type: 'not.loaded.AppOp']],
            'missing defining member')

        then:
        thrown(IllegalArgumentException)

        when:
        ProductDescriptor.fromStruct(contract() + [preparation: [mode: 'joint', type: 'not.loaded.AppOp',
            jar: 'lib/missing.jar']], 'undeclared defining member')

        then:
        thrown(IllegalArgumentException)

        expect:
        def complete = ProductDescriptor.fromStruct(contract() + [preparation: [mode: 'joint', type: 'not.loaded.AppOp',
            jar: 'lib/schema.jar']], 'joint Package')
        complete.preparerType() == 'not.loaded.AppOp'
        complete.roleJar('preparerJar') == 'lib/schema.jar'
    }

    def 'existing KlumAST Jackson output selects only descriptor fields and omits absent roles'() {
        given:
        def application = ProductDescriptor.fromStruct(contract(), 'application projection')
        def operatorInput = [format: '1', representation: 'compiled', runtime: '1', kind: 'operator',
                             id: 'operator', version: '1', jars: ['lib/schema.jar'],
                             roots: [environment: [type: 'not.loaded.Environment', jar: 'lib/schema.jar', schemas: []]]]
        def operator = ProductDescriptor.fromStruct(operatorInput, 'operator projection')

        expect:
        application.toStruct() == contract()
        application.toStruct().keySet().toList() == ['format', 'representation', 'runtime', 'kind', 'id', 'version',
                                                   'jars', 'roots', 'preparation', 'renderer', 'targets', 'scripts']
        operator.toStruct() == operatorInput
        operator.preparerType() == null
        operator.roleJar('preparerJar') == null
        !operator.toStruct().containsKey('renderer')
        !operator.toStruct().containsKey('provided')
        !operator.toStruct().roots.containsKey('application')
    }

    def 'producer preserves escaped and Unicode scalars without normalization: #label'() {
        given:
        def expected = contract()
        expected.id = scalar
        expected.version = scalar
        expected.provided = [operator: [id: scalar, version: scalar]]
        def source = temporary.resolve('input.json')
        def output = temporary.resolve('package.yaml')
        Files.writeString(source, JsonOutput.toJson(expected))

        when:
        PackageDescriptorWriter.main([source.toString(), output.toString()] as String[])
        def emitted = ProductDescriptor.read(Files.readAllBytes(output), output.toString())

        then:
        emitted.toStruct() == expected
        emitted.id() == scalar
        emitted.version() == scalar
        emitted.operatorId() == scalar
        emitted.operatorVersion() == scalar
        emitted.scriptEntries() == expected.scripts.entries
        emitted.targetOwners().keySet() == expected.targets[0].types.toSet()

        where:
        label             | scalar
        'NEL'             | 'a\u0085b'
        'line separators' | 'a\u2028b\u2029c'
        'CR LF tab'       | 'a\r\n\tb'
        'quotes slash'    | 'a"\\b\'c'
        'NUL and control' | 'a\u0000b\u0001c'
        'Unicode'         | 'Grüße-λ-世界-😀'
        'combining marks' | 'a-e\u0301-é-b'
        'BOM'             | 'a\ufeffb'
        'YAML tokens'     | 'null: [true, yes, 01] # text'
    }

    def 'unrepresentable scalar emission fails before replacing an existing descriptor'() {
        given:
        def expected = contract()
        // Java Strings may carry unmatched UTF-16 surrogates. The trusted Schema
        // accepts this data; SnakeYAML cannot emit this particular sequence exactly.
        expected.id = 'a' + (char) 0xd800 + 'b'
        def source = temporary.resolve('input.json')
        def output = temporary.resolve('package.yaml')
        def json = JsonOutput.toJson(expected)
        Files.writeString(source, json)
        assert ProductDescriptor.read(json.getBytes('UTF-8'), 'original').toStruct() == expected
        Files.writeString(output, 'previous descriptor')

        when:
        PackageDescriptorWriter.main([source.toString(), output.toString()] as String[])

        then:
        def failure = thrown(IllegalArgumentException)
        failure instanceof KlumYamlException
        failure.operation == KlumYamlException.Operation.EMIT
        failure.reason == KlumYamlException.Reason.ENCODING
        Files.readString(output) == 'previous descriptor'
    }

    def 'producer emits readable fixed plain keys and quoted String values'() {
        when:
        def text = new String(ProductDescriptor.fromStruct(contract(), 'readable fixture').yaml(), 'UTF-8')

        then:
        text.startsWith('format: "1"\nrepresentation: "compiled"\nruntime: "1"\nkind: "application"\n')
        text.contains('roots:\n  application:\n    type: "not.loaded.Application"\n    jar: "lib/schema.jar"\n')
        text.contains('entries:\n    - "20-second.render.groovy"\n    - "10-first.render.groovy"\n')
        !text.readLines().any { it.stripLeading().startsWith('\"') || it.stripLeading().startsWith("'") }
    }

    def 'bounded parser rejects malformed unsafe or untyped input: #problem'() {
        when:
        read(input)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message.contains('untrusted-package')
        !failure.message.contains('EXECUTED')

        where:
        problem             | input
        'syntax'            | 'roots: [unterminated'
        'root sequence'     | '[one, two]'
        'root scalar'       | 'throw new AssertionError("EXECUTED")'
        'multiple docs'     | 'id: first\n---\nid: second\n'
        'inline merge'      | '<<: {id: hidden}\nid: visible\n'
        'quoted merge key'  | '"<<": {id: hidden}\nid: visible\n'
        'nested merge'      | 'roots: {application: {<<: {type: hidden}, type: visible}}'
        'root duplicate'    | 'id: first\nid: second\n'
        'nested duplicate'  | 'roots:\n  application:\n    type: first\n    type: second\n'
        'scalar alias'      | 'id: &id example\nversion: *id\n'
        'collection alias'  | 'roots: &root {}\nrenderer: *root\n'
        'unused anchor'     | 'id: &id example\n'
        'JVM tag'           | '!!java.net.URL [https://invalid.example]'
        'custom tag'        | '!package {}'
        'standard set tag'  | '!!set {id: null}'
        'nested tag'        | 'roots: {application: !!java.lang.Class not.loaded.Type}'
        'depth'             | 'roots: ' + ('[' * 20) + ('x') + (']' * 20)
        'byte limit'        | '#' + ('x' * 65536)
        'scalar CSV list'   | JsonOutput.toJson(contract() + [jars: 'lib/schema.jar,lib/renderer.jar'])
        'numeric string'    | JsonOutput.toJson(contract() + [runtime: 1])
        'boolean string'    | JsonOutput.toJson(contract() + [id: true])
        'null field'        | JsonOutput.toJson(contract() + [id: null])
        'list item map'     | JsonOutput.toJson(contract() + [jars: [[jar: 'lib/schema.jar']]])
        'unknown root key'  | JsonOutput.toJson(contract() + [dependencies: []])
        'type selector'     | JsonOutput.toJson(contract() + ['$type': 'java.lang.Runtime'])
        'nested type selector' | JsonOutput.toJson(contract() + [roots: [application: [type: 'not.loaded.Application', jar: 'lib/schema.jar', schemas: [], '$type': 'java.lang.Runtime']]])
        'list as object'    | JsonOutput.toJson(contract() + [renderer: ['not.loaded.Renderer', 'lib/renderer.jar']])
    }

    def 'malformed UTF-8 is invalid descriptor data with source context'() {
        when:
        ProductDescriptor.read([0xc3, 0x28] as byte[], 'invalid-utf8-package')

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message.contains('invalid-utf8-package')
    }

    def 'intrinsic relationships fail through ordinary Schema validation: #problem'() {
        given:
        def input = contract()
        mutation(input)

        when:
        ProductDescriptor.fromStruct(input, 'invalid contract')

        then:
        thrown(IllegalArgumentException)

        where:
        problem                 | mutation
        'application root'      | { it.roots.remove('application') }
        'renderer required'     | { it.remove('renderer') }
        'empty jars'            | { it.jars = [] }
        'empty targets'         | { it.targets[0].types = [] }
        'duplicate targets'     | { it.targets[0].types = ['example.Type', 'example.Type'] }
        'invalid target'        | { it.targets[0].types = ['invalid/path'] }
        'undeclared owner'      | { it.targets[0].jar = 'lib/missing.jar' }
        'repeated owner'        | { it.targets << [jar: 'lib/schema.jar', types: ['example.Other']] }
        'repeated cross-owner type' | {
            it.jars << 'lib/other.jar'
            it.targets << [jar: 'lib/other.jar', types: [it.targets[0].types.first()]]
        }
        'schema traversal'      | { it.roots.application.schemas = ['../outside.schema.json'] }
        'schema case alias'     | { it.roots.application.schemas = ['App.schema.json', 'APP.schema.json'] }
        'blank schema'          | { it.roots.application.schemas = [''] }
        'undeclared jar'        | { it.roots.application.jar = 'lib/absent.jar' }
        'duplicate jars'        | { it.jars += ['lib/schema.jar'] }
        'case alias jars'       | { it.jars += ['lib/SCHEMA.jar'] }
        'empty scripts'         | { it.scripts.entries = [] }
        'overlapping scripts'   | { it.scripts.helpers = ['10-first.render.groovy'] }
        'case alias script parents' | { it.scripts.helpers = ['helpers/One.groovy', 'Helpers/Two.groovy'] }
        'case alias scripts'    | { it.scripts.helpers = ['first.groovy', 'FIRST.groovy'] }
        'empty identity'        | { it.id = '' }
        'padded identity'       | { it.id = ' example' }
        'Unicode blank identity' | { it.id = '\u2000' }
        'control padded identity' | { it.id = '\u0000example' }
        'Unicode blank version' | { it.version = '\u2000' }
        'control padded version' | { it.version = '1\u0000' }
        'Unicode blank Operator id' | { it.provided = [operator: [id: '\u2000', version: '1']] }
        'control padded Operator id' | { it.provided = [operator: [id: 'ops\u0000', version: '1']] }
        'Unicode blank Operator version' | { it.provided = [operator: [id: 'ops', version: '\u2000']] }
        'control padded Operator version' | { it.provided = [operator: [id: 'ops', version: '\u00001']] }
        'partial operator'      | { it.provided = [operator: [id: 'operator']] }
        'operator roles'        | { it.kind = 'operator'; it.roots.environment = it.roots.application }
    }
}
