// SPDX-License-Identifier: Apache-2.0
package records.apps

import com.blackbuild.klum.ast.DSL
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
}

final class Preparer implements AppOpPreparer<Orders, Environment> {
    Checked prepare(PackageMetadata metadata, Orders app, Environment environment, FactBindings bindings) {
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
