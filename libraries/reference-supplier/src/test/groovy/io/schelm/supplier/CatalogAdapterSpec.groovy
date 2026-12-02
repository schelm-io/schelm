// SPDX-License-Identifier: Apache-2.0
package io.schelm.supplier

import com.blackbuild.klum.ast.*
import com.blackbuild.klum.ast.layer3.AutoCreate
import groovy.transform.CompileStatic
import spock.lang.Specification

class CatalogAdapterSpec extends Specification {
    def 'typed adapter accepts the public generated Builder in one active root lifecycle'() {
        given:
        // The catalog generator owns this mapping wrapper around its list-shaped records.
        def source = GeneratedCatalog.Create.FromStruct([records: [[partitions: 3]]])
        def selected = AuthorModels.environment()
        when:
        def application = CatalogFixtureApplication.Create.With(catalog: source, environment: selected) {}
        then:
        application.catalog.is(source)
        application.messaging.deadLetter.partitions == 3
        application.messaging.facts.is(selected.messaging)
        source.records*.partitions == [3]
        // The supported interface is not the concrete NeutralKafka$Builder implementation.
        NeutralKafka_DSL.Builder.isInterface()
        NeutralKafka_DSL.Builder.getMethod('deadLetter', Map, Closure).returnType == io.schelm.api.WriteOnlyTopic_DSL.Builder
    }
}

@DSL class GeneratedCatalog { List<CatalogRecord> records }
@DSL class CatalogRecord { Integer partitions }
@DSL class CatalogFixtureApplication {
    @Field(FieldType.LINK) GeneratedCatalog catalog
    @Field(FieldType.LINK) SupplierEnvironment environment
    NeutralKafka messaging
    @AutoCreate void adaptCatalog() {
        List<Integer> counts = catalog.records.collect { it.partitions }
        def selectedFacts = environment.messaging
        messaging {
            facts selectedFacts
            TypedCatalogAdapter.populate(delegate as NeutralKafka_DSL.Builder, counts)
        }
    }
}

@CompileStatic
final class TypedCatalogAdapter {
    static void populate(NeutralKafka_DSL.Builder builder, List<Integer> counts) {
        assert counts.size() == 1 : 'This neutral Supplier declares one deadLetter Topic'
        builder.deadLetter([partitions: counts[0]])
    }
}
