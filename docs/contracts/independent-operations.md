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

Register the deployment descriptor and its Operations project in
`schelm-repo.yaml`. The catalog owns their association and the assignment
selection. Each Operations project lists its supported stages and profiles.

```yaml
# schelm-repo.yaml
deployments:
  orders:
    descriptor: deployments/orders/schelm.yaml
    operationsContext: platform
    assignments: {test: assignments/orders-test.yaml}
operationsProjects:
  platform: {project: ops.schelm.yaml}
stages:
  test: {production: false}
```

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
models:
  application: models/orders.yaml
render:
  defaultNamespace: orders
  output: published/orders
```

```sh
schelm resolve --deployment orders
schelm schemas --deployment orders
schelm render --deployment orders -e test
```

Each context shares one Operator pin per stage. Each deployment owns its own
Application pin for that stage. The checkout shares the verified `.schelm`
cache. Production requires both pins for a paired command. Test can use local
selection evidence. Use `resolve --write-lock` to update the selected role's
pin after choosing a new version, and review it with the authored inputs.
See [stage-aware archive admission](package-distribution.md#stage-aware-archive-admission).
Resolving and rendering Orders preserves Billing's reviewed inputs and output.
Choose a separate output base for Billing, such as `published/billing`. Each base contains one publication per stage.
For a named deployment, choose an output beneath its own directory or declare
its destination in `render.output`. This lets each publication protect the
other deployment's stage inputs and output.

`render` to a directory and `schemas` check neighboring descriptors and
Operations projects before replacing generated files. This includes a root deployment's stage-specific schema directory in a checkout with named deployments.
An unreadable or invalid neighbor blocks publication, and the diagnostic names
the descriptor and any Operations project it could identify as the failing source.
Rendering to stdout evaluates only the selected deployment.

`schemas` exports the declared original schema bytes and `associations.yaml`
to `schemas/<stage>/deployments/<id>/`. The associations use
checkout-relative paths. The keyed Environment body schema describes the YAML
payload for a stage whose key comes from the invocation.

## Selecting original Facts

Use [YAML database publications](../adopter-journey/database-publications.md) for
the shipped PostgreSQL route. Inventory handles identify originals for
assignments and replacement. Publication keys select an original by exact
advertised contract within the effective stage inventory. See the
[binding vocabulary](../../CONTEXT.md#binding-vocabulary).

A typed group can expose a map of keyed Facts. Each registration carries its
member path within the group. The Environment explicitly names the groups it
exports.

```groovy
Iterable<FactEntry> factEntries() {
    endpoints.collect { key, fact -> FactEntry.named(key, fact, ['endpoints', key], InventoryEndpoint) }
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
the preparer. A duplicate handle, duplicate inventory occurrence of one
original, or conflicting publication reports both origins. Publications conflict
at the same scope, exact advertised Class and publication key. The joint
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

## Composing a stage

An Operator can declare independently completed roots under
`roots.fragments`. Each alias names a `fact` or `group` role, a concrete
type and its exact original bundled JAR. For example, an Operator producer
can include these entries in its existing `schelmPackage.descriptor`.

```groovy
roots.fragments = [
    postgres: [role: 'fact', type: 'team.ops.Endpoint', jar: 'lib/team-ops-2.0.jar'],
    databaseGroup: [role: 'group', type: 'team.ops.Endpoints', jar: 'lib/team-ops-2.0.jar']
]
roots.environment.stageOverrideMembers = ['registryBasePath', 'archivePolicy']
```

Generate each root's schema and the builder-body schema for each keyed
root. Put the generated resources in that root's defining JAR. The Gradle
Package producer records the resources from the exact selected member. A
group follows the explicit `FactProvider` pattern above. Keyed Facts can be
authored directly in ordinary typed maps when the concrete Schema supports
keys. A single-Fact file uses the explicit key supplied by the plan,
including when its concrete type is unkeyed.

Declare the selected files in the Operations project alongside the Operator
profiles. Paths are relative to the checkout. Basenames and dot suffixes are
case-sensitive. Each selected fragment needs exactly one route. With no
`routes` member, `databases.yaml` selects `databaseGroup` and
`*.database.yaml` selects `postgres` when the selected Operator offers those
aliases. An explicit routes list supplies the entire route table.

```yaml
shared:
  - {path: inventory/databases.yaml}
routes:
  - {fileName: databases.yaml, root: databaseGroup}
  - {suffix: .database.yaml, root: postgres}
stages:
  test:
    environment: stages/common.yaml
  prod:
    environment: stages/common.yaml
    overlay: stages/prod.yaml
    fragments:
      - {path: inventory/main.database.yaml, key: pg-main, replaces: [pg-main]}
```

```yaml
# inventory/databases.yaml
endpoints:
  pg-main: {host: database.test}
  pg-archive: {host: archive.test}
```

```yaml
# inventory/main.database.yaml
host: database.prod
```

```yaml
# stages/common.yaml
registryBasePath: registry.test
primary:
  endpoints:
    backup: {host: backup.internal}
```

```yaml
# stages/prod.yaml
registryBasePath: registry.prod
archivePolicy: {databaseKey: backup}
```

In Prod, the `pg-main` replacement has the same concrete Class as the
shared Fact. Bindings see the new original instance while provenance also
retains the shared origin. `pg-archive` continues to refer to its original
instance, and the final Environment resolves the new archive policy against
its inline `backup` Fact. The stage must supply exactly one replacement
occurrence under the declared handle. It displaces every publication attached
to the shared original, including publications from group getters. The
replacement supplies its complete publication set, which can differ from
the shared original's set. The host checks inventory and publication conflicts
before preparation.

An overlay is a YAML partial Struct for a YAML Environment. The allowed
commands are scalar replacements and a complete new unkeyed owned child.
The base must leave that child absent. The reserved `externalFacts` LINK is
supplied by the host. YAML reserves the LINK as an input member. A trusted
Groovy Environment can use the seeded LINK and must retain that exact object
after completion. The generated Builder handles both documents with
their respective source paths. KlumAST m.5 calls `@PostApply` for both
applications of commands. The assembled graph reaches `@PostTree` and final
validation once, after both documents have applied. The
[documentary test](../../modules/api/src/test/groovy/io/schelm/api/FactInventorySpec.groovy),
“shared and stage sources preserve replacements and compose the Environment
once,” asserts those lifecycle counts and the selected object identities.

`schelm schemas` uses the same file routes as `schelm render`. It associates
explicit checkout-relative fragment paths with the original group or
single-Fact payload schemas. Overlay admission reads the compiled Builder
metadata without initializing Package classes. The partial Environment schema projects the allowed properties
of the generated Environment body. Root members become optional in the
partial view, and required child members retain their constraints. The
loader checks cross-document rules such as child absence in the base.
Use complete Environment documents for other shapes. Unlisted fragments
are ignored.

## Upgrade a shared Operator

Two deployments can use the same Operations context and keep their own reviewed
Application pins. For example, `neutral-api-service` and `neutral-sync-service`
share `platform` in a Test stage configured with `lock: required`.

Change the selected Operator version in the existing context from `1.8.0` to
`1.8.1`. Until Operations updates the shared pin, ordinary resolve rejects
both deployments because the pin still selects `1.8.0`.

```sh
schelm resolve --operations platform -e test --write-lock
schelm resolve --deployment neutral-api-service -e test
schelm resolve --deployment neutral-sync-service -e test
```

The first command updates `locks/test/operations/platform.lock`. Both
Application selections and their reviewed pins stay byte-for-byte identical.
Each deployment then admits the new Operator archive separately and checks
the exact original contract JARs it needs.

If a later Operator update changes a contract used only by Sync, writing the
Operator pin can succeed and the API deployment can still admit the pair.
Sync's paired resolve and render reject the changed contract before Models or
Scripts run, preserving its previous output and Application pin. Run each
affected deployment's joint render and checks before promoting the update.

The [executable specification](../../modules/cli/src/test/groovy/io/schelm/cli/SchemaExportSpec.groovy)
covers “upgrade one shared Operator pin and admit each deployment
independently,” including both compatible pairs and the rejected Sync pair.

## Granting Application Operations changes

The repository binds a deployment to one Operations context and grants
Application changes by context, deployment ID and stage. Each grant names a
checkout-relative contribution directory. It must be disjoint from Operations
source roots, other deployments' grant roots and reserved checkout paths.
Adjacent files still need explicit selection.

```yaml
# schelm-repo.yaml (excerpt)
deployments:
  orders: {descriptor: workloads/orders/descriptor.yaml, operationsContext: central}
operationsProjects:
  central: {project: ops/central/project.yaml}
stages:
  test: {production: false}
applicationOperations:
  central:
    orders:
      test:
        sourceRoot: workloads/orders/ops-inputs
        additions: true
        replacements: true
        replaceHandles: [pg-archive]
        assignments: true
```

```yaml
# workloads/orders/descriptor.yaml (in addition to the usual Package and Model selection)
operationsChanges:
  test:
    fragments:
      - {path: workloads/orders/ops-inputs/dedicated.database.yaml, key: orders-dedicated}
      - {path: workloads/orders/ops-inputs/faster-archive.database.yaml, key: pg-archive, replaces: [pg-archive]}
    assignments: workloads/orders/ops-inputs/assignments.yaml
```

In the Operations project, declare the `.database.yaml` suffix route to the
Operator's `postgres` Fact root, and list the original `pg-archive` under
`shared`. Author the dedicated and replacement YAML bodies with the Operator's
PostgreSQL fields, such as `keys: [orders.dedicated]` and `keys: [orders.audit]`
respectively. The assignment body `roles: {primaryRecords.audit: orders-dedicated}`
redirects the Orders role to the new Fact. For example, render supplies
`dedicated.test.internal` for primary and `archive.fast.test.internal` for archive
when the two bodies use those hosts.

An omitted switch denies its operation. An omitted `replaceHandles` allows
any eligible shared handle when replacement is enabled. An empty list allows
none. The replacement key must match its sole declared handle. The new Fact
must have the original's exact concrete Class and supplies the whole new
publication set. An Operations stage replacement reserves its handle.
An Application assignment conflicts with a repository assignment for the same
deployment and stage.

`schelm ops validate --deployment orders` includes the granted fragments in
the Operator inventory, and `schelm ops schemas --deployment orders` exports
their payload associations and the selected assignment schema association.
`schelm ops validate --operations central` reports the shared inventory,
including the original archive Fact. Role binding runs during paired rendering.
The [documentary selection test](../../modules/cli/src/test/groovy/io/schelm/cli/RepositorySelectionSpec.groovy),
“a deployment uses its repository grant and standalone Operations uses the
shared plan,” exercises these scopes and the selected origins. The
[finished-Package qualification](../../qualification/qualify-independent-operations.py)
renders both endpoints and exercises denied requests and custom Operator roots.

## Promoting one Application patch through stage branches

Prepare Test, Staging and Prod branches from a common baseline. Set
`activeStage: test`, `staging` or `prod` in each branch's `schelm-repo.yaml`.
Keep each stage's Operations Environment, Facts and role assignments in its
own explicit plan. Give Orders a `render.output` of `published/orders`.
A branch can use any name. The optional `-e` selector asserts the checkout's
active stage.

Build the new Application ZIP once. Record its SHA-256 from the producer
artifact. Make a topic from the common baseline changing just
`workloads/orders/deployment.yaml` to select the exact new Package and
`workloads/orders/application.yaml` to select the intended workload version.
Leave the logical database selector `orders.database` in the Application Model.
Record the topic's Model blob with
`git rev-parse promote/orders-patch:workloads/orders/application.yaml`.

```sh
git switch verify-candidate
git merge --no-ff promote/orders-patch
schelm resolve --deployment orders -e test
schelm ops validate --deployment orders -e test
schelm render --deployment orders -e test

git switch acceptance-line
git merge --no-ff promote/orders-patch
schelm resolve --deployment orders -e staging
schelm render --deployment orders -e staging

git switch -c candidate/orders-production release-line
git merge --no-ff promote/orders-patch
schelm resolve --deployment orders -e prod
# The previous Application pin is stale. Review the deliberate update.
schelm resolve --deployment orders -e prod --write-lock
git diff -- locks/prod/deployments/orders.lock
schelm render --deployment orders -e prod
```

Compare the final descriptor and Model blobs with the topic before rendering
each candidate. The same finished ZIP and Model produce
`primary.test.internal`, `primary.staging.internal` and
`primary.prod.internal` under `published/orders/<stage>/`. The stage's
assignment selects the concrete Fact. Resolve once per optional-stage
selection and replay from the verified cache. For Prod, keep the reviewed
shared Operator pin and review the new Application pin with the promotion.
If the Operator pin is missing, write it explicitly with
`schelm resolve --operations shared -e prod --write-lock` before updating the
Application pin. A missing or stale required pin leaves the previous render
in place.

Regenerate schemas in each stage with `schelm schemas --deployment orders`
and `schelm ops schemas --deployment orders`. Generate the Operations YAML
modelines with `schelm ops ide --deployment orders --editor vscode`. Keep
stage-specific modelines with the stage-owned input files so the promoted
Application Model can keep the same blob. The
[stage selection test](../../modules/cli/src/test/groovy/io/schelm/cli/RepositorySelectionSpec.groovy),
“one stage assertion governs all targets and resolves production lock policy,”
checks the policy and assertion. The
[independent Operations qualification](../../qualification/qualify-independent-operations.py),
`exercise_stage_branches`, merges the topic locally, compares both Git blobs
and the archive digest, follows the generated modelines to their schemas,
replays with the patch source absent and verifies the three published endpoints.

## Operations-only authoring

The [Operations workbench](../../modules/cli/README.md#operations-workbench)
uses the same typed file plan as render. A deployment and its registered
Operations context share the Operator's proof. To write the Prod pin directly,
run `schelm resolve --operations platform -e prod --write-lock` and review
`locks/prod/operations/platform.lock`. The workbench uses the Operator ZIP and
the stage's applicable evidence.
`ops validate` admits and completes the Operator Models and checks the effective
inventory. Pair-specific assignments and joint checks run when rendering.
`ops schemas` exports Operator authoring resources and path
associations with the same data-only boundary as full schema export.
`ops template` also links the compiled roots without initializing them before
creating an incomplete YAML outline. Editor mapping output uses the same
associations and is available by explicit request.
