# Independent Operations delivery

Build the Application Package once against the Engine API and any shared Fact
contracts it consumes. Each Operator Package carries its own concrete Environment
and the original shared contract JARs. The same finished Application can run
with a different Operator or an upgraded Environment layout when both Operators
carry the exact shared artifacts.

## Publishing a shared contract

Publish a reusable contract as an ordinary unclassified Maven JAR. Add it to the
Application's actual compile dependencies and make it visible to `bundled`
through the normal runtime graph. Declare the class used by the Application as
an anchor.

```groovy
schelmPackage {
    contractRequirements = ['records.audit': [
        artifact: 'example.records:records-contract:1.0',
        types: ['records.AuditFacts']
    ]]
    contractCompileClasspath(configurations.compileClasspath)
}
```

When a separate project compiles the consumer, pass that project's compile
configuration. The Package plugin compares the selected main JAR and bytes from
that configuration with the bundled selection. It subtracts only that artifact.
Its transitive dependencies still follow their ordinary ownership. The Engine
provided closure is resolved separately.

Declare the same coordinates and anchors in the Operator's
`schelmPackage.contractExports`. The plugin obtains the owner from the actual
bundled selection and keeps the original JAR. The Application descriptor records
the digest of its compile artifact. An Operator carrying a rebuilt JAR at the
same coordinates or a different contract version fails admission. The Application
can continue using that version while independently upgrading its bundled Supplier.

## Selecting a deployment

Save one typed `OperationsProject` as `ops.schelm.yaml` in the checkout, or embed
it under `operations` in the deployment. Each named profile supplies one exact
Operator Package. The default profile is named `default`. An explicit stage map
chooses one complete Environment document per stage. With no map, `-e test`
selects `environments/test.yaml`. The stage argument supplies the KlumAST key.

```yaml
# ops.schelm.yaml
operatorProfiles:
  default:
    package: {id: team-ops, version: '1.0', location: packages/team-ops-1.0.zip}
stages:
  test: {environment: stages/test.yaml}
```

```yaml
# deployments/orders/schelm.yaml
deploymentId: orders
applicationPackage: {id: orders, version: '2.0', location: packages/orders-2.0.zip}
operationsProject: ops.schelm.yaml
models:
  application: models/orders.yaml
  factAssignments: {test: assignments/orders-test.yaml}
render:
  defaultNamespace: orders
  output: published/orders
```

```sh
schelm resolve . --deployment orders
schelm schemas . --deployment orders
mkdir -p published
schelm render . --deployment orders -e test
```

Each deployment has its own `schelm.lock` with the selected profile name and
the two exact product pins. Review it with that deployment's descriptor and
authored inputs. The checkout shares the verified `.schelm`
cache. A change to the selected Package versions requires a fresh lock for the
affected deployment. `resolve` creates a missing lock and verifies an existing
one. `render` and `schemas` read the reviewed lock and verified local archives.
Resolving and rendering Orders preserves Billing's reviewed inputs and output.
Choose a different `render.output` for Billing, for example `published/billing`.
For a named deployment, choose an output beneath its own directory or declare
its destination in `render.output`. This lets each publication protect the
other deployment's stage inputs and output.

`render` to a directory and `schemas` check neighboring descriptors and
Operations projects before replacing generated files. This includes the root
deployment's `schemas/` directory in a checkout with named deployments.
An unreadable or invalid neighbor blocks publication, and the diagnostic names
the descriptor and any Operations project it could identify as the failing source.
Rendering to stdout evaluates only the selected deployment.

`schemas` exports the declared original schema bytes and `associations.yaml`
to the selected deployment's `schemas/`. The associations use
checkout-relative paths. The keyed Environment body schema describes the YAML
payload for a stage whose key comes from the invocation.

## Selecting original Facts

A typed group can expose a map of keyed Facts. Each registration carries its
member path within the group. The Environment explicitly names the groups it
exports.

```groovy
Iterable<FactEntry> factEntries() {
    endpoints.collect { key, fact -> new FactEntry(key, fact, ['endpoints', key]) }
}
```

```yaml
# stages/test.yaml
primary:
  endpoints:
    pg-main: {host: database.test}
```

```yaml
# assignments/orders-test.yaml
roles: {database: pg-main}
```

The host completes the Environment and checks all registrations before calling
the preparer. A repeated key or instance identifies both member paths. The joint
preparer receives `FactBindings` already scoped to the Application and stage.

```groovy
InventoryEndpoint selected = bindings.require('database', 'database', null, InventoryEndpoint)
assert selected.is(environment.primary.endpoints['pg-main'])
```

The provider keeps the original object. The host checks assignment claims before
it reads any AppOp exports. Trivial preparation requires empty assignments.
See the [documentary test](../../modules/api/src/test/groovy/io/schelm/api/FactInventorySpec.groovy),
“a completed keyed group and its assignment expose the original Fact,” for the
same registration and identity assertion.

The [archived CLI qualification](../../qualification/qualify-independent-operations.py)
builds Orders and Billing with different Supplier releases and selects one frozen
Orders ZIP with three independently compiled Operator products.
