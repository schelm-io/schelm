// SPDX-License-Identifier: Apache-2.0
package records.apps

import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Field
import com.blackbuild.klum.ast.FieldType
import com.blackbuild.klum.ast.PostTree
import com.blackbuild.klum.ast.Struct
import com.blackbuild.klum.ast.Validate
import io.schelm.api.Application
import io.schelm.api.Environment
import io.schelm.api.FactBindings
import io.schelm.api.PackageMetadata
import io.schelm.api.PostgresFacts
import io.schelm.binding.Provides
import io.schelm.renderer.AppOpPreparer
import jakarta.validation.constraints.NotBlank
import records.supplier.RecordsSettings
import records.supplier.RecordsSupplier
import records.supplier.RecordsView

@DSL class Orders extends Application {
    @NotBlank String name
    RecordsSettings records
    RecordsSettings primaryRecords
    @Field(FieldType.LINK) RecordsCatalog catalog

    @PostTree void applyCatalog() {
        if (catalog == null) return
        String key = catalog.publicationKey
        primaryRecords { publicationKey key }
    }

    @Validate void verifyCatalogLink() {
        if (catalog != null) assert catalog.is(RecordsCatalog.constructed.get())
    }
}

@DSL class RecordsCatalog {
    static final ThreadLocal<RecordsCatalog> constructed = new ThreadLocal<>()
    @Struct.Required @NotBlank String publicationKey

    @Validate void rememberConstructedValue() { constructed.set(this) }
}

final class Preparer implements AppOpPreparer<Orders, Environment> {
    Checked prepare(PackageMetadata metadata, Orders app, Environment environment, FactBindings bindings) {
        if (Boolean.getBoolean('schelm.qualify.noImperativePreparation'))
            throw new IllegalStateException('Archived imperative preparer tripwire')
        def records = bindings.view(RecordsView, 'records')
        def primary = bindings.view(RecordsView, 'primaryRecords')
        assert records.source.is(app.records)
        assert primary.source.is(app.primaryRecords)
        assert environment.facts.values().any { it.is(records.audit) }
        assert environment.facts.values().any { it.is(primary.audit) }
        RecordsSupplier.checkArchive(records.audit)
        new Checked(records.audit, primary.audit)
    }
}

final class Checked {
    final PostgresFacts archive
    final PostgresFacts primary

    Checked(PostgresFacts archive, PostgresFacts primary) {
        this.archive = archive
        this.primary = primary
    }

    @Provides('records/archive')
    PostgresFacts archive() { archive }

    @Provides('records/primary')
    PostgresFacts primary() { primary }
}
