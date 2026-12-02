// SPDX-License-Identifier: Apache-2.0
package io.schelm.api

import com.blackbuild.klum.ast.*
import com.blackbuild.klum.ast.layer3.AutoCreate
import com.blackbuild.klum.ast.runtime.KlumObjectSupport
import spock.lang.Specification
import spock.lang.TempDir

class DeclaredDataInputSpec extends Specification {
    @TempDir File directory

    def 'YAML and JSON preserve the same ordered exact scalar tree'() {
        given:
        def yaml = source('catalog.yaml', '''values: [false, 0, "", [], {}, null, 123456789012345678901234567890, 1.234567890123456789]
entries: {events: {partitions: 3}}
''')
        def json = source('catalog.json', '''{"values":[false,0,"",[],{},null,123456789012345678901234567890,1.234567890123456789],"entries":{"events":{"partitions":3}}}''')

        expect:
        ModelFileLoader.readData(yaml) == ModelFileLoader.readData(json)
        ModelFileLoader.readData(json).keySet().toList() == ['values', 'entries']
        ModelFileLoader.readData(json).values[7] instanceof BigDecimal
        ModelFileLoader.loadData(DataCatalog, source('typed.json', '{"entries":{"events":{"partitions":3}}}')).entries.events.partitions == 3
    }

    def 'strict JSON rejects #description without input dumps'() {
        when:
        ModelFileLoader.readData(source('bad.json', text))

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message.contains('bad.json#')
        !failure.message.contains('SECRET_')

        where:
        description | text
        'duplicate' | '{"entries":{},"entries":{"SECRET_DUPLICATE":1}}'
        'trailing'  | '{} {"SECRET_TRAILING":true}'
        'root list' | '["SECRET_LIST"]'
        'NaN'       | '{"n":NaN}'
        'infinity'  | '{"n":1e1001}'
        'comment'   | '{/* SECRET_COMMENT */}'
        'syntax'    | '{"field":"SECRET_VALUE","broken":}'
    }

    def 'both authoring frontends see context before input and complete one lifecycle'() {
        given:
        def catalog = DataCatalog.Create.FromStruct([entries: [events: [partitions: 3]]])
        def environment = DataEnvironment.Create.One('prod')
        File file = source('application.' + extension, text)
        DataTrace.events.clear()
        def before = KlumObjectSupport.of(catalog.entries.events).modelPath

        when:
        def model = ModelFileLoader.load(DataApplication, file, [environment: environment, topicCatalog: catalog])

        then:
        DataTrace.events == ['create', 'authored', 'apply', 'auto', 'default', 'tree', 'validate']
        model.environment.is(environment)
        model.topicCatalog.is(catalog)
        model.topicCatalog.entries.events.is(catalog.entries.events)
        KlumObjectSupport.of(catalog.entries.events).modelPath == before
        model.result == 3

        where:
        extension | text
        'yaml'    | "checkContext: {}\n"
        'groovy'  | 'checkContext()'
    }

    def 'reserved context cannot be authored or defaulted for an omitted input'() {
        given:
        DataDefaults.catalog = DataCatalog.Create.With {}
        when:
        ModelFileLoader.load(DataApplication, source('replace.yaml', 'topicCatalog: {}'), [topicCatalog: null])
        then:
        thrown(IllegalArgumentException)

        when:
        ModelFileLoader.load(DefaultedDataApplication, source('default.yaml', '{}'), [topicCatalog: null])
        then:
        def failure = thrown(IllegalArgumentException)
        failure.message.contains('replaced or defaulted')
    }

    def 'omitted optional LINK has null context before authoring without a null named factory argument'() {
        when:
        def model = ModelFileLoader.load(OptionalDataApplication, source('optional.' + extension, text), [topicCatalog:null])
        then:
        model.topicCatalog == null
        where:
        extension | text
        'yaml' | 'checkAbsent: {}'
        'groovy' | 'checkAbsent()'
    }

    private File source(String name, String text) { def f = new File(directory, name); f.text = text; f }
}
class DataDefaults { static DataCatalog catalog }

class DataTrace { static List<String> events = [] }
@DSL class DataEntry { @Key String name; Integer partitions }
@DSL class DataCatalog { Map<String, DataEntry> entries }
@DSL class DataEnvironment extends Environment {}
@DSL class DataApplication {
    @Required @Field(FieldType.LINK) DataEnvironment environment
    @Required @Field(FieldType.LINK) DataCatalog topicCatalog
    Integer result
    @PostCreate void created() { DataTrace.events << 'create' }
    @Builder.Method void checkContext() {
        assert environment.name == 'prod'
        assert topicCatalog.entries.events.partitions == 3
        DataTrace.events << 'authored'
    }
    @PostApply void applied() { DataTrace.events << 'apply' }
    @AutoCreate void adapt() { result = topicCatalog.entries.events.partitions; DataTrace.events << 'auto' }
    @Default void defaults() { DataTrace.events << 'default' }
    @PostTree void tree() { DataTrace.events << 'tree' }
    @Validate void valid() { assert result == 3; DataTrace.events << 'validate' }
}
@DSL class DefaultedDataApplication {
    @Field(FieldType.LINK) DataCatalog topicCatalog
    @PostCreate void fallback() { topicCatalog DataDefaults.catalog }
}
@DSL class OptionalDataApplication {
    @Field(FieldType.LINK) DataCatalog topicCatalog
    @Builder.Method void checkAbsent() { assert topicCatalog == null }
}
