# Stage-specific database assignment

Order needs one database for orders and a second for audit. Billing needs one
database. Both applications use the same PostgreSQL contract. Operations decides
which database each role uses in each stage.

The executable example lives in the Order Schema build. Its small Application
and Environment schemas use the same Model loader as ScHelm. The example
projects connection endpoints from the completed Models.

## Authoring the Models

The Operator declares `pgA`, `pgB` and `pgC` as `PostgresFacts` fields.
[Test configures all three and Prod configures two](order-schema/src/test/resources/fact-assignment/environments.yaml).
The names identify fields within an Environment, so `pgA` in Test and `pgA` in
Prod are separate objects with different hosts.

The [example schemas](order-schema/src/test/groovy/io/schelm/order/factassignment/DatabaseAssignmentModels.groovy)
declare Order's `database` and `audit` roles and Billing's `database` role.
All three use `AssignedPostgres`, which adds a String input to the existing
ScHelm `Postgres` Domain and inherits its typed `facts` LINK.

In the [Order base](order-schema/src/test/resources/fact-assignment/order.yaml),
Operations assigns these names:

```yaml
version: '1.0.0'
database: { factName: pgB }
audit: { factName: pgC }
```

[Order's Prod specialization](order-schema/src/test/resources/fact-assignment/order-prod.yaml)
sets `database.factName` to `pgA`. The base assignment for `audit` still applies.
[Billing in Test](order-schema/src/test/resources/fact-assignment/billing-test.yaml)
specifies `database.factName: pgA`.

## Constructing and reading the Application

The caller loads the Environment Model first and selects the completed
Environment. The Application loader receives that instance as context. The
example applies the Prod specialization to the active Application Builder with
`applyStruct` before `AUTO_LINK`. A CLI checkout can instead point
`models.application` at a complete effective Application file. The CLI's
`-e prod` flag selects the Environment. The checkout still supplies the
Application file explicitly.

The example's local `@AssignPostgres` lifecycle annotation looks up the
selected name in `environment.facts`. It sets the LINK only when empty and checks
the Fact type. Validation preserves an explicit Groovy link if it identifies a
Fact in the selected Environment and agrees with any supplied `factName`.
Missing or invalid selections, wrong types and conflicting links fail during
construction. `factName` and `@AssignPostgres` belong to this example's schemas.

A renderer can read `application.database.facts.host` and
`application.database.facts.port` directly. The `facts` object is the same
instance held by the completed Environment.

| Application | Stage | Database endpoint | Audit endpoint |
| --- | --- | --- | --- |
| Order | Test | `pg-b.test.internal:5432` | `pg-c.test.internal:5432` |
| Billing | Test | `pg-a.test.internal:5432` | |
| Order | Prod | `pg-a.prod.internal:5432` | `pg-c.prod.internal:5432` |

## Run the example

Use Java 21 and the isolated Maven repository prepared for the
[Order build](README.md#build-and-ide-use). From `examples/order` run:

```sh
./gradlew "-Dmaven.repo.local=/absolute/path/to/repository" :order-schema:test \
  --tests io.schelm.order.factassignment.DatabaseAssignmentSpec
```

The [specification](order-schema/src/test/groovy/io/schelm/order/factassignment/DatabaseAssignmentSpec.groovy)
loads the four YAML files, asserts the endpoints above and verifies reference
identity, failed lookups and explicit-link conflict handling.
