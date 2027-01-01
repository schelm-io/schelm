# Publish PostgreSQL from Operations YAML

## Bind the Records Supplier twice

Orders uses one Records component for its archive and again for its primary
storage. The Supplier publishes the semantic settings and Canvas view in one
library JAR. The Schema exposes the selector field and the authored Application
Model chooses a PostgreSQL publication key. The view
receives the original completed settings with `@FromModel` and the original
Fact with `@Requires`. Write the requirement's prose on the donor field.

```groovy
@DSL class RecordsSettings { String publicationKey }

@Canvas final class RecordsView {
    @Donor @FromModel RecordsSettings source

    /** Storage selected by this Records integration. */
    @Donor @Requires(from = 'publicationKey') PostgresFacts audit
}
```

In the Groovy producer apply the AnnoDocimal capture configuration described
under [Inspect selected preparation](#inspect-selected-preparation).

Orders owns two `RecordsSettings` children, `records` and `primaryRecords`.
Its build takes the published Supplier dependency and selects one occurrence per
child. The Package plugin records the original defining JAR for each mount.
This excerpt comes from the [Gradle producer in the qualification](../../qualification/qualify-independent-operations.py).

```groovy
dependencies {
    implementation 'example.records.qualification:records-supplier:3.0'
}
configurations.bundled.extendsFrom(configurations.implementation, configurations.runtimeOnly)
schelmPackage {
    schema.preparation = [mode: 'joint', type: 'records.apps.Preparer', views: [
        [type: 'records.supplier.RecordsView', mount: 'records', sourceMember: 'records'],
        [type: 'records.supplier.RecordsView', mount: 'primaryRecords', sourceMember: 'primaryRecords']
    ]]
    descriptor = schema
}
```

Here `schema` is the Application descriptor map defined in the same block.
The [preparer](../../qualification/fixtures/StockOrders.groovy) retrieves the
two views with `bindings.view(RecordsView, 'records')` and
`bindings.view(RecordsView, 'primaryRecords')`. It checks that each view has
its selected original child and Fact and applies the Supplier's archive
endpoint policy. Its checked view publishes both Facts for the
[render Script](../../qualification/fixtures/stock-records.render.groovy).

```yaml
# models/orders.yaml
version: 3.0.0-rc.1
name: orders
records: {publicationKey: orders.audit}
primaryRecords: {publicationKey: orders.database}
```

Orders builds and releases the ZIP independently using the Engine's
`PostgresFacts` contract. The deployment selects the Operations Package and
Models. Its lock pins the Packages. See the [independent delivery journey](independent-delivery.md)
for an Application and multiple Operations Package releases that share a custom contract.

## Supply the Records inventory

Select the shipped `reference-ops` Operations Package and its default
`*.database.yaml` route. Operations authors YAML using the supplied Schema.
For Test, the keyed Environment body in `stages/common.yaml` is `{}`.

```yaml
# ops.schelm.yaml
profiles:
  default:
    package:
      id: reference-ops
      version: 0.1.0-SNAPSHOT
      location: packages/ops-package-0.1.0-SNAPSHOT.zip
shared:
  - {path: inventory/primary.database.yaml, key: pg-main}
  - {path: inventory/archive.database.yaml, key: pg-archive}
stages:
  test: {environment: stages/common.yaml}
  prod:
    environment: stages/common.yaml
    fragments:
      - {path: inventory/primary-prod.database.yaml, key: pg-main, replaces: [pg-main]}
      - {path: inventory/dedicated.database.yaml, key: pg-dedicated}
```

```yaml
# inventory/primary.database.yaml
keys: [orders.database, billing.database]
description: Storage for current orders.
host: primary.test.internal
port: 5432
```

```yaml
# inventory/archive.database.yaml
keys: [orders.audit]
description: Long-term order records.
host: archive.test.internal
port: 5432
```

```yaml
# schelm.yaml
deploymentId: orders
applicationPackage:
  id: orders
  version: 3.0.0-rc.1
  location: packages/orders-package-3.0.0-rc.1.zip
models:
  application: models/orders.yaml
render:
  defaultNamespace: orders
  output: published/orders
```

Register both documents and the stage policy in `schelm-repo.yaml`.

```yaml
deployments:
  orders:
    descriptor: schelm.yaml
    operationsContext: platform
operationsProjects:
  platform: {project: ops.schelm.yaml}
stages:
  test: {production: false}
  prod: {production: true}
```

`pg-main` is an inventory handle and its two publication keys advertise the
same original under `PostgresFacts`. See the [binding vocabulary](../../CONTEXT.md#binding-vocabulary).

In Prod, `primary-prod.database.yaml` replaces `pg-main` as a whole. It sets
`host: primary.prod.internal` and `keys: [orders.database]`, dropping the
shared `billing.database` alias for Prod. An optional assignment file selected
by `deployments.orders.assignments.prod` in the repository policy redirects just the primary Records role.
The dedicated original publishes `production.dedicated` and has host
`dedicated.prod.internal`.

```yaml
# assignments/orders-prod.yaml
roles: {primaryRecords.audit: pg-dedicated}
```

## Inspect and render the selected stage

```sh
schelm resolve . -s test
schelm schemas . -s test
schelm ops validate . -s test
schelm ops inspect ./schelm.yaml -s test
schelm render . -s test
```

The text report shows `records.audit → pg-archive` and
`primaryRecords.audit → pg-main`. Exit `0` means both mounted roles and
their Model inputs are satisfied for the admitted Test selection. Change
only the archive alias to `another.audit` and inspection returns `13`,
with the missing `records.audit` row and the original `pg-archive` still
in the inventory. If the optional `primaryRecords` child is absent and no
known blocker exists, inspection returns `14` with pending source and
selector evidence. Joint preparation, imperative demand and rendering
remain unassessed in each report.

For Prod, write and review the Operations pin first and the Application pin
second. Pass `--format json` to retain the role proofs and exact Package,
declaration and occurrence identities.

```sh
schelm resolve --operations platform -s prod --write-lock
schelm resolve --deployment orders -s prod --write-lock
schelm ops inspect --deployment orders -s prod --format json
```

To check a missing pin, start with this admitted Prod pair. Remove one of
the pins, invoke inspection and restore that pin before checking the other.
Each missing role pin produces a `LOCK` diagnostic and exit `6` with empty
report stdout. An applicable stale pin also fails admission. Optional stages
can use verified local evidence for either role without a pin.

See the [workbench report guide](../../modules/cli/README.md#inspect-a-deployments-declared-operations)
for the versioned format.

With the approved Packages and selected files, the callable host can inspect
the declarations and independently completed Models before constructing the
views. [“Bind two Records occurrences to stock Operations YAML”](../../qualification/fixtures/PreparationCompletenessDocumentaryTest.groovy)
shows the real setup. It obtains the verified Packages via
`PackageResolver.admit` with the selected stage and its role-specific proof, creates one loader over
their original JARs, completes the Application with `ModelFileLoader` and
supplies `OperationsSources` for the stage and its two default-routed fragments.
The CLI gets this selection from the Operations plan.

```groovy
def plan = PreparationCompleteness.admit(appPackage, operator, loader)
def inventory = OperationsModels.inspectInventory(operator, sources, checkout, 'test', loader)
def rows = plan.inspect('test', app, inventory, null).bindings()
    .collectEntries { [(it.declaration().role()): it] }

assert rows['records.audit'].resolution().handle() == 'pg-archive'
assert rows['primaryRecords.audit'].resolution().handle() == 'pg-main'
```

Without the Application Model the selector-backed requirements are pending.
Changing only the archive publication key to `another.audit` still passes
intrinsic `ops validate`. Render fails at preparation for `records.audit`
and preserves prior output. Even two resolved rows leave joint checks such
as the archive endpoint policy to the actual preparer.

Successful Test render produces this ConfigMap excerpt.

```yaml
kind: ConfigMap
metadata:
  name: orders
data:
  archiveHost: archive.test.internal
  primaryHost: primary.test.internal
```

The [archived CLI qualification](../../qualification/qualify-independent-operations.py)
executes this journey from `exercise_stock_records`. It checks the reported
roles against the finished Package bytes and checks the exit statuses for
satisfied, missing and pending evidence. Leaving both declared bindings
satisfied while changing the archive endpoint to `blocked.test.internal`
still yields inspection exit `0`. Render then rejects the archive endpoint
and preserves the previous output.

Of the two ConfigMap data entries, only `primaryHost` changes in Prod, first to
`primary.prod.internal` with replacement alone and then to
`dedicated.prod.internal` with the assignment.

## Render Orders with YAML databases

Use the shipped `reference-ops` Operations Package with the Order Application
Package. Order asks for two `PostgresFacts` publications, `database` and
`auditDatabase`. The reference Operations Package's `postgres` fragment accepts
`*.database.yaml` files through the default route.

In the checkout, write the two independently completed database Models.

```yaml
# inventory/main.database.yaml
keys: [database, billing.database]
description: Central PostgreSQL instance
host: pg-main.internal
port: 5432
```

```yaml
# inventory/audit.database.yaml
keys: [auditDatabase]
host: pg-audit.internal
port: 5432
```

Add the two files to the registered Operations project. Keep the existing Test stage's platform
inputs in `stages/test.yaml` and omit its inline `database` and
`auditDatabase` fields so the two files supply those publications.

```yaml
# ops.schelm.yaml
profiles:
  default:
    package:
      id: reference-ops
      version: 0.1.0-SNAPSHOT
      location: packages/ops-package-0.1.0-SNAPSHOT.zip
shared:
  - {path: inventory/main.database.yaml, key: pg-main}
  - {path: inventory/audit.database.yaml, key: pg-audit}
stages:
  test: {environment: stages/test.yaml}
```

```sh
schelm resolve . -s test
schelm schemas . -s test
schelm ops validate . -s test
schelm render . -s test
```

The schema association for both database files uses
`io.schelm.ops.ReferencePostgres.schema.json`. The Order ConfigMap's embedded
`application.yaml` includes the following endpoint.

```yaml
order:
  database:
    host: pg-main.internal
    port: 5432
```

The [documentary test](../../integration/reference-render/src/test/groovy/io/schelm/demo/DatabasePublicationsDocumentaryTest.groovy)
“Order renders the endpoint from a YAML database publication” asserts that
value using the original database Model. Its inventory evidence shows one
`pg-main` with the description “Central PostgreSQL instance” and both aliases. The
[archive qualification](../../qualification/qualify-cli-distribution.py)
also runs the default file route, schema export, validation and render with the
extracted CLI and the published Packages.

## Replace an original or assign a role

`pg-main` is the inventory handle. The two strings in `keys` publish the same
original under `PostgresFacts`. A stage can replace `pg-main` with another
`ReferencePostgres` document and declare `replaces: [pg-main]`. The replacement's
keys are its complete publication set. Other stages keep their originals.

A deployment can assign `database` to an effective handle that already
advertises `PostgresFacts`. That assignment redirects only the role. The
other original and its publication keys are still available to other roles.

```yaml
# assignments/orders-prod.yaml, selected by deployments.orders.assignments.prod in schelm-repo.yaml
roles: {database: pg-dedicated}
```

## Move one deployment to a new database

Use the [central checkout layout](gitops-repositories.md#central-operations-shared-by-two-deployments).
In this example Orders and Billing are independent deployments of the same
finished Records Application. Both Application Models select
`primaryRecords: {publicationKey: platform.database}`. Keep `pg-main`
and `pg-archive` from the central inventory. Add a second primary database
to the shared project before changing any assignments. The existing Prod
replacement of `pg-main` still applies in Prod. A Fact under `shared` is
available across the project's stages, subject to explicit replacements.
Model selectors and stage assignments determine which original supplies each
role. To make `pg-new` available only in Test, list its file under
`stages.test.fragments` instead.

```yaml
# ops/platform/project.yaml (shared inventory)
shared:
  - {path: ops/platform/databases/primary.database.yaml, key: pg-main}
  - {path: ops/platform/databases/new.database.yaml, key: pg-new}
  - {path: ops/platform/databases/archive.database.yaml, key: pg-archive}
```

```yaml
# ops/platform/databases/primary.database.yaml
keys: [platform.database]
host: primary.test.internal
port: 5432
```

```yaml
# ops/platform/databases/new.database.yaml
keys: [platform.database.next]
host: new.test.internal
port: 5432
```

Each original has its own inventory handle and publishes a distinct key
under `PostgresFacts`. Resolve and validate the Test inventory. Resolve both
deployment pairs and render them. The `primaryHost` in each ConfigMap is
`primary.test.internal` while both Models still select `platform.database`.
Provision the new database and verify data migration through your external
Operations workflow before directing a live workload to it.

```sh
schelm resolve --operations platform -s test
schelm ops validate --operations platform -s test
schelm resolve --deployment orders -s test
schelm render --deployment orders -s test
schelm resolve --deployment billing -s test
schelm render --deployment billing -s test
```

Establish the Prod outputs too. If the central checkout still needs its
reviewed Prod pins, write and review the shared Operations pin and the two
Application pins first.

```sh
schelm resolve --operations platform -s prod --write-lock
schelm resolve --deployment orders -s prod --write-lock
schelm resolve --deployment billing -s prod --write-lock
```

Resolve both Prod pairs to verify the pins and populate a cold checkout's
local Package cache before validation and rendering.

```sh
schelm resolve --deployment orders -s prod
schelm resolve --deployment billing -s prod
schelm ops validate --operations platform -s prod
schelm render --deployment orders -s prod
schelm render --deployment billing -s prod
```

The Prod inventory includes `pg-new` in this shared example. Both Prod
ConfigMaps still use `primary.prod.internal` through the replacement at
`pg-main`. Retain the rendered ConfigMaps from both stages for comparison.

In `schelm-repo.yaml`, select one assignment file for Orders in Test.
Billing keeps its existing registration.

```yaml
# schelm-repo.yaml (Orders registration)
deployments:
  orders:
    descriptor: workloads/orders/deployment.yaml
    operationsContext: platform
    assignments: {test: assignments/orders-test.yaml}
```

```yaml
# assignments/orders-test.yaml
roles: {primaryRecords.audit: pg-new}
```

Render both deployments in both stages again.

```sh
schelm render --deployment orders -s test
schelm render --deployment billing -s test
schelm render --deployment orders -s prod
schelm render --deployment billing -s prod
```

Check `published/orders/test/application.yaml`
for `primaryHost: new.test.internal` and
`published/billing/test/application.yaml` for
`primaryHost: primary.test.internal`. Check that both Prod ConfigMaps
still report `primaryHost: primary.prod.internal`. All four ConfigMaps
retain the archive endpoint.
The [archived CLI example](../../qualification/qualify-independent-operations.py)
`exercise_database_cutover` checks the endpoints before and after the
assignment. It compares Billing's Test ConfigMap, both Prod ConfigMaps
and all three Prod pins byte-for-byte.

The assignment redirects just the declared Orders role. A stage replacement
changes the entire original at a handle and supplies its complete publication
set for that stage, affecting consumers of that effective inventory. Keep
`pg-main` while any deployment or stage needs its handle or keys. Before
removing it, check the affected bindings and renders. If the stable key should
follow the new database, transfer `platform.database` to `pg-new` in one
reviewed change without advertising it twice. Review any remaining explicit
assignments at the same time. Removing an authored Fact changes the render
inputs. Infrastructure provisioning, migration and decommissioning run in
the external Operations workflow.

## Inspect selected preparation

The callable preparation result describes the views selected by the finished
Application Package. It reads a Plain requirement's constructor `@param` or
a Canvas requirement's original donor-field Javadoc. A declaration without
retained prose has an empty prose value. Source inputs such as
`@FromModel RecordsSettings source` have their own context rows.

In the Groovy producer module, apply the AnnoDocimal Gradle plugin from the
pinned KlumAST build classpath. It retains Groovydoc comments and parameter
names during compilation.

```groovy
apply plugin: 'com.blackbuild.annodocimal.groovy-plugin'
```

In the documentary producers, the compile classpath separately supplies
`anno-docimal-global-ast:1.0.2`. Its
`InlineJavadocsGlobalTransformation` captures the authored comments. The
qualification checks that provider and reads the resulting documentation
from the finished constructor and field with producer sources absent.

For Java Plain views, retain names with `-parameters`, include
`com.blackbuild.annodocimal:anno-docimal-annotations:1.0.2` as `compileOnly`
and add `com.blackbuild.annodocimal:anno-docimal-apt:1.0.2` to
`annotationProcessor`. Annotate the class with `@InlineJavadocs` and write
ordinary constructor `@param` Javadoc. The [AnnoDocimal project](https://github.com/blackbuild/anno-docimal)
documents the capture mechanism. The [Java RecordsSelection](../../qualification/fixtures/RecordsSelection.java)
is compiled separately from the reader. Its exact constructor parameter
`database` yields “Database selected by the primary Records Model.” from
the finished Supplier JAR. The undocumented `auxiliary` parameter remains
valid and its prose is absent.

The independent Orders fixture mounts the Supplier's `RecordsView` twice.
The YAML Application Model selects different names from the two owned children.

```yaml
records: {publicationKey: orders.audit}
primaryRecords: {publicationKey: orders.database}
```

In a callable host with the verified Packages and their shared class loader,
read the declarations first. The Operations collector can then independently
complete the selected stage and inspect its known publications. Supply that
inventory and the independently completed Application to evaluate the roles.

```groovy
def plan = PreparationCompleteness.admit(appPackage, operator, loader)
def declarations = plan.declarations('test')
def inventory = OperationsModels.inspectInventory(operator, operationsSources, checkout, 'test', loader)
def result = plan.inspect('test', app, inventory, null)
def rows = result.bindings().collectEntries { [(it.declaration().role()): it] }

assert rows.database.status() == SATISFIED
assert rows.database.resolution().matchedKey() == 'orders.database'
assert rows['records.audit'].resolution().matchedKey() == 'orders.audit'
```

Both mounts report “Storage selected by this Records integration.” from the
same compiled donor field. Their occurrence records retain different source
members and origins. The Plain `database` requirement reports “PostgreSQL
storage for completed orders.” and `auxiliary` has no retained prose.

With the Application Model unavailable, the fixed `database` key can still
resolve and the selector-backed `records.audit` is pending. A known named
publication is also pending if an unevaluated publication could duplicate its
address. An explicit assignment of `database` to the known admitted `primary`
handle resolves that role and lists both eligible aliases. An assignment to
a handle whose only matching advertisement is unevaluated remains pending.
The inventory can report pending or conflicting inputs independently.

When the `primaryRecords` child is missing, a fixed requirement resolves even
when its occurrence nominates that child. A dynamic requirement that uses
the child resolves by assignment without a selector value. The separate
`@FromModel` input on the mixed Records view remains pending, so actual
preparation still needs the original child before it can construct any view.

Declaration inspection runs before any authored input read. Evaluation reads
supported authored properties on completed Models. It records selection
evidence. The selected constructor phase can separately record delivery of
the original inputs actually passed to a constructor. The result marks
imperative demand as `UNASSESSED`. The `unverifiedAssignments()` list reports
supplied roles outside the selected declarations with their targets and
source file/member. For example, `dedicatedArchive` and `recrods.audit` are
both `UNVERIFIED` in inspection. The preparer can claim `dedicatedArchive`
when the Model calls for it. Joint preparation still rejects an unclaimed
`recrods.audit`. For trivial preparation, inspection also reports that
the Package cannot consume assignments. `schelm ops validate` checks
Operations inputs on their own.

[PreparationCompletenessDocumentaryTest](../../qualification/fixtures/PreparationCompletenessDocumentaryTest.groovy),
“Inspect compiled Orders and Records inputs before delivering any originals”
and “Report assignments supplied to trivial preparation” assert the callable
results using finished artifacts from the independent Operations qualification.
The [archived CLI check](../../qualification/qualify-independent-operations.py)
exercises the assignment claims during render.

## Publish from a custom Operations Schema

Declare the consumer-facing contract and one JavaBean selector on the selected
Fact type. A `String` selects one key. A typed `Collection<String>` selects
multiple keys. A public provision getter can also publish one of its owning
group's nominated originals. When that getter has a selector, the group owns
the selector property.

```groovy
import com.blackbuild.klum.ast.DSL
import io.schelm.api.PostgresFacts
import io.schelm.binding.Provides

@DSL
@Provides(type = PostgresFacts, from = 'keys')
class RegionalPostgres extends PostgresFacts {
    List<String> keys
}
```

Publish deliberate aliases with nonempty, case-sensitive keys such as
`billing.database` or `ops/billing`. Each exact contract and key has one
provider in the effective inventory. A typed group can also use
`FactEntry.named(handle, fact, members, Contract)` to advertise a fixed key
that matches its handle. See [independent Operations](../contracts/independent-operations.md#selecting-original-facts)
for custom groups and stage composition.
