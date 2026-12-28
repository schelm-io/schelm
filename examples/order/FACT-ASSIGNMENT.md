# Stage-specific database assignment

Order needs one database for orders and a second for audit. Billing needs one
database. Both use the same PostgreSQL contract. Operations decides which
database supplies each role in a given Environment.

## Reusing one completed Application

The Application declares both required Domains. The same
[Order Model](order-schema/src/test/resources/fact-assignment/order.yaml)
works in Test and Prod. Operations configures Fact slots and assigns them
in the [Environment Model](order-schema/src/test/resources/fact-assignment/environments.yaml).

```yaml
environments:
  test:
    factAssignments:
      order: { roles: { database: pgB, records.audit: pgC } }
  prod:
    factAssignments:
      order: { roles: { database: pgA, records.audit: pgC } }
```

The example omits the inventory here. Each key such as `pgC` selects an
original Fact in that Environment. A role such as `records.audit` is scoped
to one Package. The Domain exposed at `records/archive` has its own Model
and construction paths.

```groovy
def order = ModelFileLoader.load(OrderDatabaseApplication, orderFile)
def environments = ModelFileLoader.load(DatabaseEnvironments, environmentFile).environments
def selected = environments.test
def bindings = FactBindings.forPackage(selected, 'order')
def primary = bindings.require('database', 'database', order.database, PostgresFacts)
def archive = bindings.mount('records', 'records').require('audit', 'archive', order.records.archive, PostgresFacts)
bindings.verifyAllAssignmentsClaimed()
assert primary.is(selected.pgB)
assert archive.is(selected.pgC)
```

Using the same `order` with Prod selects `prod.pgA` and `prod.pgC`.
Returning to Test again selects its original objects. The Application retains
its original access requirements throughout. Unknown Fact names, wrong
contract types and mismatching trusted explicit selections fail during
preparation. A Package can deliberately choose a unique-type policy for a role
with no named assignment. Multiple matching Facts then produce an ambiguity.

The [documentary scenario](order-schema/src/test/groovy/io/schelm/order/factassignment/DatabaseAssignmentSpec.groovy)
`the same completed Application borrows Facts from Test then Prod then Test`
asserts the output and reference identity. Its
[Schema fixture](order-schema/src/test/groovy/io/schelm/order/factassignment/DatabaseAssignmentModels.groovy)
defines the Supplier-shaped Records Provider and the two independent roots.
