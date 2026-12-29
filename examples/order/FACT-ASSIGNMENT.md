# Stage-specific database assignment

Order needs one database for orders and a second for audit. Billing needs one
database. Both use the same PostgreSQL contract. Operations decides which
database supplies each role in a given Environment.

## Reusing one completed Application

The Application declares both required Domains. The same
[Order Model](order-schema/src/test/resources/fact-assignment/order.yaml)
works in Test and Prod. Operations configures Facts in each stage Environment
and selects a [Test assignment file](order-schema/src/test/resources/fact-assignment/order-test.yaml)
and a [Prod assignment file](order-schema/src/test/resources/fact-assignment/order-prod.yaml)
in the Order deployment.

```yaml
# assignments/orders-test.yaml
roles: {database: pgB, records.audit: pgC}
```

Each assignment target such as `pgC` is the inventory handle of an original
Fact in that Environment. A role such as `records.audit` is scoped to one
Package. The Domain exposed at `records/archive` has its own Model and
construction paths. See the [binding vocabulary](../../CONTEXT.md#binding-vocabulary).

```groovy
def order = ModelFileLoader.load(OrderDatabaseApplication, orderFile)
def selected = ModelFileLoader.loadKeyed(DatabaseEnvironment, testFile, 'test', DatabaseEnvironment.classLoader)
def assignments = ModelFileLoader.loadKeyed(FactAssignments, assignmentFile, 'order', FactAssignments.classLoader)
def bindings = FactBindings.forPackage(selected, 'order', assignments)
def primary = bindings.require('database', 'database', order.database, PostgresFacts)
def archive = bindings.mount('records', 'records').require('audit', 'archive', order.records.archive, PostgresFacts)
bindings.verifyAllAssignmentsClaimed()
assert primary.is(selected.pgB)
assert archive.is(selected.pgC)
```

Using the same `order` with Prod selects `prod.pgA` and `prod.pgC`.
Returning to Test again selects its original objects. The Application retains
its original access requirements throughout. Unknown handles, wrong
contract types and mismatching trusted explicit selections fail during
preparation. A Package can deliberately choose a unique-type policy for a role
with no named assignment. Two distinct originals advertising the exact
contract then produce an ambiguity. Several aliases of one original count once.

The [documentary scenario](order-schema/src/test/groovy/io/schelm/order/factassignment/DatabaseAssignmentSpec.groovy)
`the same completed Application borrows Facts from Test then Prod then Test`
asserts the output and reference identity. Its
[Schema fixture](order-schema/src/test/groovy/io/schelm/order/factassignment/DatabaseAssignmentModels.groovy)
defines the Supplier-shaped Records Provider and the two independent roots.
