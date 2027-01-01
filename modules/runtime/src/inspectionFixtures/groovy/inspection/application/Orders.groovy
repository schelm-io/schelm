// SPDX-License-Identifier: Apache-2.0
package inspection.application

import com.blackbuild.klum.ast.Builder
import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Field
import com.blackbuild.klum.ast.FieldType
import com.blackbuild.klum.ast.Key
import com.blackbuild.klum.ast.PostCreate
import com.blackbuild.klum.ast.PostTree
import com.blackbuild.klum.ast.Required
import com.blackbuild.klum.ast.Struct
import com.blackbuild.klum.ast.Validate
import inspection.contract.Endpoint
import io.schelm.api.Application
import io.schelm.api.Environment
import io.schelm.api.FactBindings
import io.schelm.api.PackageMetadata
import io.schelm.artifact.ArtifactChecks
import io.schelm.artifact.ArtifactFinalizer.Assignment
import io.schelm.artifact.ArtifactSnapshot
import io.schelm.binding.FromModel
import io.schelm.binding.Requires
import io.schelm.renderexec.ContributionContent
import io.schelm.renderexec.ContributionLedger
import io.schelm.renderer.ApplicationPackageRenderer
import io.schelm.renderer.JointPreparer
import io.schelm.renderer.PackageRenderContext
import io.schelm.renderer.RenderOutput

import static inspection.contract.Observation.record

@DSL
class Orders extends Application {
    @Struct.Name("catalog-source")
    @Field(FieldType.LINK) Catalog catalog
    @Struct.Name("optional-catalog-source")
    @Field(FieldType.LINK) Catalog optionalCatalog
    String databaseKey
    Records records

    @Builder.Method void observeRecipe(String step) { record('recipe', step) }

    @PostCreate void observeLinks() {
        if (catalog?.observeRootLinks) record('root links', [catalog.databaseKey, optionalCatalog?.databaseKey])
    }
    @PostTree void deriveDatabaseKey() { databaseKey = catalog.databaseKey }
    @Validate void observeCompletion() { record('application', this) }
}

@DSL
@Struct.Naming(Struct.Naming.Profile.KEBAB_CASE)
class ProfiledOrders extends Orders {
    @Field(FieldType.LINK) Catalog unaliasedCatalog
}

@DSL
@Struct.Naming(Struct.Naming.Profile.KEBAB_CASE)
class ManagedOrders extends Orders {
    @Struct.Name('service-key') @Required @Struct.Required String serviceName
    @Struct.Name('version') @Field(FieldType.LINK) Catalog versionAlias
    @Struct.RawData Map<String, Object> metadata = [:]
    List<String> features = []

    @PostCreate void observeManagedVersion() { record('root version', version) }
}

@DSL
class KeyedOrders extends Application {
    @Key String deploymentName
    @Field(FieldType.LINK) Catalog catalog

    @PostCreate void observeKey() { record('keyed root', [deploymentName, version, catalog.databaseKey]) }
    @Validate void observeCompletedLink() { record('keyed link', catalog) }
}

@DSL
class Catalog {
    @Required String databaseKey
    boolean observeRootLinks
    String outputCheck
    @Validate void observeCompletion() { record('data', this) }
}

@DSL
class Records {
    String label
    String version
}

final class OrderView {
    final Endpoint endpoint

    OrderView(@Requires(from = 'databaseKey') Endpoint database) {
        this.endpoint = database
        record('view', database)
    }
}

final class RecordsView {
    RecordsView(@FromModel Records source, @Requires('inventory.primary') Endpoint endpoint) {
        record('records view', [source, endpoint])
    }
}

final class OrdersPreparer implements JointPreparer<Orders, Environment> {
    OrdersPreparer() { record('preparer constructor', this) }

    @Override
    Object prepare(PackageMetadata metadata, Orders orders, Environment environment, FactBindings bindings) {
        def endpoint = bindings.view(OrderView).endpoint
        assert endpoint.is(environment.facts.primary)
        assert endpoint instanceof Endpoint
        record('prepare', endpoint)
        new Object()
    }
}

final class OrdersRenderer implements ApplicationPackageRenderer {
    OrdersRenderer() { record('renderer constructor', this) }

    @Override
    RenderOutput render(PackageMetadata metadata, Environment environment, Application application,
                        PackageRenderContext context) {
        record('render', context.classLoader())
        String check = ((Orders) application).catalog.outputCheck
        if (check == null) return new RenderOutput(new ContributionLedger([], []), [], [])
        def origin = new ContributionLedger.Origin(null, 'inspection', 0, 0, 'text', 0)
        def contribution = new ContributionLedger.Contribution(new ContributionContent('checked fixture', 'text/plain'), origin)
        new RenderOutput(new ContributionLedger([contribution], []), [Assignment.single(0, 'summary.txt')],
                [new ArtifactChecks.Request<>(new OrdersOutputCheck(), check)])
    }
}

final class OrdersOutputCheck implements ArtifactChecks.Check<String> {
    @Override
    List<ArtifactChecks.Finding> check(ArtifactSnapshot snapshot, String policy) {
        record('required check', policy)
        assert snapshot.artifacts().first().content() == 'checked fixture'
        if (policy == 'exception') throw new IllegalStateException('required check threw')
        policy == 'reject' ? [new ArtifactChecks.Finding(ArtifactChecks.Status.VIOLATION, 'FIXTURE_CHECK',
                'Required check rejected the output', [], null)] : []
    }
}
