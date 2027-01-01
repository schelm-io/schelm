// SPDX-License-Identifier: Apache-2.0
package io.schelm.distribution

import groovy.json.JsonOutput
import com.fasterxml.jackson.databind.ObjectMapper
import io.schelm.runtime.ManagedMember
import spock.lang.Specification
import spock.lang.TempDir
import java.nio.file.Files
import java.nio.file.Path

class PackagedSchemasSpec extends Specification {
    @TempDir Path temporary
    PackageResolverSpec fixture
    Path checkout
    String root = 'example.App.schema.json'
    String override = 'example.Inputs.schema.json'
    String ops = 'example.Ops.schema.json'
    String body = 'example.Ops.builder-body.schema.json'
    String prefix = PackagedSchemas.PREFIX
    byte[] rootBytes = '{ "description": "Grüße", "$ref": "#/$defs/Body", "$defs": {"Body": {"type":"object"}} }\r\n'.getBytes('UTF-8')
    byte[] overrideBytes = '{"$defs":{"Body":{"type":"object"}},"type":"object"}\n'.bytes

    def setup() {
        fixture = new PackageResolverSpec(temporary: temporary)
        checkout = Files.createDirectory(temporary.resolve('checkout'))
    }

    PackageResolver.Admission products(Map<String, byte[]> appResources = [:], Map<String, byte[]> opsResources = [:], Map changes = [:], boolean privateCopy = false) {
        def appEntries = ['example/App.class': [0, 1] as byte[], 'example/Inputs.class': [0, 1] as byte[], (prefix + root): rootBytes, (prefix + override): overrideBytes]
        appResources.each { key, value -> if (value == null) appEntries.remove(prefix + key); else appEntries[prefix + key] = value }
        def appChanges = ['roots.application.schemas': [root, override]] + changes
        def appMembers = ['lib/app.jar': PackageResolverSpec.jar(appEntries)]
        if (privateCopy) appMembers['lib/private.jar'] = PackageResolverSpec.jar(['private/library/Implementation.class': [0, 1] as byte[], (prefix + override): overrideBytes])
        def application = fixture.product('application', appChanges, appMembers)
        admit(new PackageResolver.Selection('sample-app', '1.0', application.toString()), operatorWithSchemas(opsResources),
            PackageResolver.AdmissionAction.RESOLVE)
    }

    private PackageResolver.Selection operatorWithSchemas(Map<String, byte[]> resources) {
        def entries = ['example/Ops.class': [0, 1] as byte[], (prefix + ops): '{}'.bytes, (prefix + body): '{}'.bytes]
        resources.each { key, value -> if (value == null) entries.remove(prefix + key); else entries[prefix + key] = value }
        def operator = fixture.product('operations', ['roots.environment.schemas': [ops, body]], ['lib/ops.jar': PackageResolverSpec.jar(entries)])
        new PackageResolver.Selection('sample-ops', '1.0', operator.toString())
    }

    def 'export reads declared resources byte for byte without loading invalid Package classes or render Scripts'() {
        when:
        def products = products()
        def before = products.application().product().jars().collectEntries { [(it.name): it.bytes] }
        def snapshot = PackagedSchemas.extract(products, [:])
        def exported = snapshot.artifacts().collectEntries { [(it.path()): it.content().getBytes('UTF-8')] }

        then:
        exported[root] == rootBytes
        exported[override] == overrideBytes
        exported.keySet().containsAll([ops, body, 'io.schelm.api.FactAssignments.builder-body.schema.json',
            'io.schelm.api.KafkaDeploymentInput.builder-body.schema.json'])
        products.application().product().jars().every { it.bytes == before[it.name] }
    }

    def 'an intrinsic Operations admission exports without Application schemas'() {
        when:
        def products = admit(null, operatorWithSchemas([:]), PackageResolver.AdmissionAction.RESOLVE)
        def exported = PackagedSchemas.extract(products, [:]).artifacts()*.path()

        then:
        products.application() == null
        exported.containsAll([ops, body, 'io.schelm.api.FactAssignments.builder-body.schema.json'])
        !(root in exported)
        !(override in exported)
    }

    def 'a managed keyed service copies only the keyless root and retains the original recursive definitions'() {
        given:
        String keyless = 'example.App.builder-body.schema.json'
        String version = 'release-version'
        Map recursive = ['$ref': '#/$defs/Keyed']
        Map properties = [(version): [type: 'string', 'x-klum-constraint-source': ManagedMember.DECLARATION],
                          domain: ['$ref': '#/$defs/Domain'], child: recursive]
        Map keylessDefinition = [type: 'object', additionalProperties: false, properties: properties, required: [version, 'domain']]
        Map keyed = keylessDefinition + [properties: properties + [id: [type: 'string']], required: [version, 'domain', 'id']]
        Map domain = [type: 'object', properties: [version: [type: 'string']], required: ['version']]
        Map document = ['$schema': 'https://json-schema.org/draft/2020-12/schema',
                        '$defs': [Keyed: keyed, Body: keylessDefinition, Domain: domain], '$ref': '#/$defs/Keyed']
        byte[] packaged = JsonOutput.toJson(document).bytes
        byte[] bodyBytes = JsonOutput.toJson(document + ['$ref': '#/$defs/Body']).bytes
        def admitted = products([(root): packaged, (keyless): bodyBytes], [:], ['roots.application.schemas': [root, keyless]])
        def contract = new ManagedMember(['version', version] as Set, root, version, keyless)

        when:
        def exported = PackagedSchemas.extractManaged(admitted, [:], false, contract, 'records@1.0 at releases/records.yaml#/version')
            .artifacts().collectEntries { [(it.path()): it.content()] }
        def json = new ObjectMapper()
        def view = json.readTree(exported['example.App.authored-input.schema.json'])
        def authored = view.at(URI.create(view.get('$ref').textValue()).fragment)
        def originalDefinitions = json.readTree(packaged).get('$defs')

        then:
        exported[root].bytes == packaged
        exported[keyless].bytes == bodyBytes
        authored.get('properties') == json.readTree(JsonOutput.toJson([domain: ['$ref': '#/$defs/Domain'], child: recursive]))
        authored.get('required') == json.readTree('["domain"]')
        authored.get('additionalProperties').booleanValue() == false
        originalDefinitions.properties().every { view.get('$defs').get(it.key) == it.value }
    }

    def 'a missing or mismatched managed service resource has no fallback to the original root'() {
        given:
        def admitted = products()
        def contract = new ManagedMember(['version'] as Set, root, 'version', service)

        when:
        PackagedSchemas.extractManaged(admitted, [:], false, contract, 'records@1.0 at releases/records.yaml#/version')

        then:
        def failure = thrown(PackagedSchemas.SchemaProblem)
        failure.resource() == root
        failure.problem().contains(diagnostic)

        where:
        service              | diagnostic
        null                 | 'requires a declared keyless body schema'
        'example.Other.json' | 'disagrees with the declared Application schema'
    }

    def 'the Application declares its complete authoring root'() {
        when:
        PackagedSchemas.extract(products([:], [:], ['roots.application.schemas': [override]]), [:])

        then:
        def failure = thrown(PackagedSchemas.SchemaProblem)
        failure.resource() == root
        failure.problem().contains('Root authoring resource is not declared')
    }

    def 'missing declared #resource identifies owning Package and never uses a private same-name resource'() {
        when:
        PackagedSchemas.extract(products([(resource): null], [:], [:], true), [:])

        then:
        def failure = thrown(PackagedSchemas.SchemaProblem)
        failure.owner().contains('sample-app:1.0')
        failure.owner().contains('lib/app.jar')
        failure.resource() == resource
        failure.problem().contains('Missing declared schema')

        where:
        resource << ['example.App.schema.json', 'example.Inputs.schema.json']
    }

    def 'output conflicts identify both Package owners even for equal schema bytes'() {
        when:
        PackagedSchemas.extract(products([(ops): '{}'.bytes], [:], ['roots.application.schemas': [root, override, ops]]), [:])

        then:
        def failure = thrown(PackagedSchemas.SchemaProblem)
        failure.owner().contains('sample-ops:1.0')
        failure.conflictingOwner().contains('sample-app:1.0')
        failure.resource() == ops
    }

    def 'root owner mismatch is still rejected before resource export'() {
        when:
        products([:], [:], ['roots.application.jar': 'lib/private.jar'])

        then:
        thrown(IllegalArgumentException)
    }

    def 'unresolved reference or invalid JSON fails the complete export: #value'() {
        when:
        PackagedSchemas.extract(products([(override): value.bytes]), [:])

        then:
        def failure = thrown(PackagedSchemas.SchemaProblem)
        failure.owner().contains('sample-app:1.0')

        where:
        value << ['{"$ref":"missing.schema.json"}', '{"$ref":"https://example.invalid/schema.json"}',
                  '{"$ref":"#/$defs/missing"}', 'not json', '{"type":"object","type":"string"}']
    }

    def 'literal data containing reference and scope keys is opaque and exported unchanged'() {
        given:
        def literal = ['$ref': 'https://invalid.example/literal', '$id': 'literal-id',
            properties: [value: ['$ref': '#/absent']], '$defs': ['$ref': 'literal-definition']]
        byte[] bytes = JsonOutput.toJson([type: 'object', default: literal, examples: [literal],
            const: literal, enum: [literal], 'x-author-data': literal,
            properties: ['$ref': [type: 'string'], '$id': [type: 'string']]]).getBytes('UTF-8')

        when:
        def snapshot = PackagedSchemas.extract(products([(override): bytes]), [:])

        then:
        snapshot.artifacts().find { it.path() == override }.content().getBytes('UTF-8') == bytes
    }

    def 'generated schema-bearing location #location checks its real reference and leaves sibling literal data alone'() {
        given:
        def schema = ['$ref': '#/$defs/Body', default: ['$ref': '#/missing-literal']]
        def nested = location.inject(schema) { child, keyword ->
            keyword in ['$defs', 'properties'] ? [(keyword): [entry: child]] :
                    keyword in ['allOf', 'anyOf'] ? [(keyword): [child]] : [(keyword): child]
        }
        // Definitions live at the resource root, just as the generator emits them.
        if (!nested.containsKey('$defs')) nested['$defs'] = [:]
        nested['$defs']['Body'] = [type: 'object']
        def valid = JsonOutput.toJson(nested).bytes
        def dangling = JsonOutput.toJson(nested).replace('#/$defs/Body', '#/$defs/Absent').bytes

        expect:
        PackagedSchemas.extract(products([(override): valid]), [:]).artifacts().find { it.path() == override }.content().bytes == valid

        when:
        PackagedSchemas.extract(products([(override): dangling]), [:])

        then:
        def failure = thrown(PackagedSchemas.SchemaProblem)
        failure.owner().contains('sample-app:1.0')
        failure.resource() == override

        where:
        location << [[], ['properties'], ['additionalProperties'], ['items'], ['allOf'],
                     ['items', 'properties'], ['properties', '$defs'], ['anyOf'],
                     ['additionalProperties', 'anyOf'], ['items', 'anyOf']]
    }

    def 'unsupported reference semantics fail at schema locations: #schema'() {
        when:
        PackagedSchemas.extract(products([(override): JsonOutput.toJson(schema).bytes]), [:])

        then:
        thrown(PackagedSchemas.SchemaProblem)

        where:
        schema << [
            ['$ref': 'example.App.schema.json#/$defs/Body'],
            ['$ref': '#'], ['$ref': '#/default'], ['$ref': '#named-anchor'], ['$ref': 42],
            ['$id': 'https://example.invalid/base'], ['$anchor': 'named'],
            ['$dynamicRef': '#name'], ['$dynamicAnchor': 'name'], ['$recursiveRef': '#'], ['$recursiveAnchor': true]
        ]
    }

    def 'percent encoding and JSON Pointer escaping in generated definition names resolve exactly'() {
        given:
        byte[] bytes = JsonOutput.toJson(['$ref': '#/$defs/example.Type_DSL%24Builder%3A%3Akeyless~1child~0name',
            '$defs': ['example.Type_DSL$Builder::keyless/child~name': [type: 'object']]]).bytes

        expect:
        PackagedSchemas.extract(products([(override): bytes]), [:]).artifacts().find { it.path() == override }.content().bytes == bytes
    }

    def 'required replay needs each reviewed pin and its local archive'() {
        given:
        def localApp = new PackageResolver.Selection('sample-app', '1.0', fixture.product('application').toString())
        def localOps = new PackageResolver.Selection('sample-ops', '1.0', fixture.product('operations').toString())
        admit(null, localOps, PackageResolver.AdmissionAction.WRITE_LOCK, PackageResolver.LockPolicy.REQUIRED)
        admit(localApp, localOps, PackageResolver.AdmissionAction.WRITE_LOCK, PackageResolver.LockPolicy.REQUIRED)
        def app = new PackageResolver.Selection('sample-app', '1.0', 'https://127.0.0.1:1/app.zip')
        def operator = new PackageResolver.Selection('sample-ops', '1.0', 'https://127.0.0.1:1/ops.zip')

        expect:
        replay(app, operator).application().product().descriptor().id() == 'sample-app'

        when:
        Files.walk(checkout.resolve('.schelm/packages')).withCloseable { paths -> paths.filter { it.fileName.toString() == 'product.zip' }.forEach { Files.delete(it) } }
        replay(app, operator)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message.contains('Missing locally resolved')
        Files.exists(appLock())

        when:
        Files.delete(appLock())
        replay(app, operator)

        then:
        def missing = thrown(IllegalArgumentException)
        missing.message.contains('Missing required Application lock')
        !Files.exists(appLock())
    }

    private Path appLock() { checkout.resolve('locks/test/deployments/orders.lock') }

    private PackageResolver.Admission replay(PackageResolver.Selection app, PackageResolver.Selection ops) {
        admit(app, ops, PackageResolver.AdmissionAction.REPLAY, PackageResolver.LockPolicy.REQUIRED)
    }

    private PackageResolver.Admission admit(PackageResolver.Selection app, PackageResolver.Selection ops,
                                             PackageResolver.AdmissionAction action,
                                             PackageResolver.LockPolicy policy = PackageResolver.LockPolicy.OPTIONAL) {
        def appPin = app == null ? null : new PackageResolver.PackagePin(app, null, appLock(), 'orders', null)
        def opsPin = new PackageResolver.PackagePin(ops, null, checkout.resolve('locks/test/operations/platform.lock'),
            'platform', 'default')
        PackageResolver.admit(checkout, 'test', policy, appPin, opsPin, action, null,
            { } as PackageResolver.BeforeLockWrite)
    }
}
