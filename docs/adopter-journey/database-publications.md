# Publish PostgreSQL from Operations YAML

## Render Orders with YAML databases

Use the shipped `reference-ops` Operator Package with the Order Application
Package. Order asks for two `PostgresFacts` publications, `database` and
`auditDatabase`. The reference Operator's `postgres` fragment accepts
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

Add the two files to the Operations project and point the deployment's
`operationsProject` at that file. Keep the existing Test stage's platform
inputs in `stages/test.yaml` and omit its inline `database` and
`auditDatabase` fields so the two files supply those publications.

```yaml
# ops.schelm.yaml
operatorProfiles:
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
schelm resolve .
schelm schemas .
schelm ops validate . -e test
schelm render . -e test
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
# assignments/orders-prod.yaml, selected by models.factAssignments.prod
roles: {database: pg-dedicated}
```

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

In the two documentary producers, the compile classpath separately supplies
`anno-docimal-global-ast:1.0.2`. Its
`InlineJavadocsGlobalTransformation` captures the authored comments. The
qualification checks that provider and reads the resulting documentation
from the finished constructor and field with producer sources absent.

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
imperative demand as unassessed. `schelm ops validate` still checks Operations
inputs on their own, and render still runs the mandatory joint checks.

[PreparationCompletenessDocumentaryTest](../../qualification/fixtures/PreparationCompletenessDocumentaryTest.groovy),
“Inspect compiled Orders and Records inputs before delivering any originals,”
asserts these results using the finished Orders, Supplier and Operator
artifacts from the independent Operations qualification.

## Publish from a custom Operator Schema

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
