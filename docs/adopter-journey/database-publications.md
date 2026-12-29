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
value using the original database Model. The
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
