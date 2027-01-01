# Independent Operations delivery

Build the Application Package once against the Engine API and any shared Fact
contracts it consumes. Each Operations Package carries its own concrete Environment
and the original shared contract JARs. The same finished Application can run
with another Operations Package or an upgraded Environment layout when both
Packages carry the exact shared artifacts.

## Publishing a shared contract

Publish a reusable contract as an ordinary unclassified Maven JAR. Add it to the
Application's actual compile dependencies and make it visible to `bundled`
through the normal runtime graph. Declare the class used by the Application as
an anchor.

```groovy
schelmPackage {
    contractRequirements = ['records.audit': [
        artifact: 'example.records.qualification:records-contract:1.0',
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

Declare the same coordinates and anchors in the Operations Package's
`schelmPackage.contractExports`. The plugin obtains the owner from the actual
bundled selection and keeps the original JAR. The Application descriptor records
the digest of its compile artifact. An Operations Package carrying a rebuilt JAR at the
same coordinates or a different contract version fails admission. The Application
can continue using that version while independently upgrading its bundled Supplier.

## Selecting a deployment

The [GitOps repository guide](../adopter-journey/gitops-repositories.md) walks
through root, shared, team-owned and mixed layouts with complete file trees.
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
profiles:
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
schelm render --deployment orders -s test
```

Each context shares one Operations pin per stage. Each deployment owns its own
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
it reads any prepared Shared Values. Trivial preparation requires empty assignments.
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

## Upgrade a shared Operations Package

Two deployments can use the same Operations context and keep their own reviewed
Application pins. For example, `backend` and `store`
share `platform` in a Dev stage configured with `lock: required`.

Change the selected Operations Package version in the existing context from `1.8.0` to
`1.8.1`. Until Operations updates the shared pin, ordinary resolve rejects
both deployments because the pin still selects `1.8.0`.

```sh
schelm resolve --operations platform -s dev --write-lock
schelm resolve --deployment backend -s dev
schelm resolve --deployment store -s dev
```

The first command updates `locks/dev/operations/platform.lock`. Both
Application selections and their reviewed pins stay byte-for-byte identical.
Each deployment then admits the new Operations Package archive separately and checks
the exact original contract JARs it needs.

If a later Operations Package changes a contract used only by Store, writing
the Operations pin can succeed and Backend can still admit the pair. Store’s
paired resolve and render reject the changed contract before Models or
Scripts run, preserving its previous output and Application pin. Run each
affected deployment's joint render and checks before promoting the update.

The [executable specification](../../modules/cli/src/test/groovy/io/schelm/cli/SchemaExportSpec.groovy)
covers “upgrade one shared Operations pin and admit each deployment
independently,” including both compatible pairs and the rejected Store pair.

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
  dev: {production: false}
applicationOperations:
  central:
    orders:
      dev:
        sourceRoot: workloads/orders/ops-inputs
        additions: true
        replacements: true
        replaceHandles: [pg-archive]
        assignments: true
```

```yaml
# workloads/orders/descriptor.yaml (in addition to the usual Package and Model selection)
operationsChanges:
  dev:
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
`dedicated.dev.internal` for primary and `archive.fast.dev.internal` for archive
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
`schelm ops validate --operations central` strictly checks the shared inventory,
including the original archive Fact. Paired `ops inspect` reports declared
bindings against the deployment inventory and includes evidence about its
selected assignments. Paired `render` exercises actual binding and joint checks.
The [documentary selection test](../../modules/cli/src/test/groovy/io/schelm/cli/RepositorySelectionSpec.groovy),
“a deployment uses its repository grant and standalone Operations uses the
shared plan,” exercises these scopes and the selected origins. The
[finished-Package qualification](../../qualification/qualify-independent-operations.py)
renders both endpoints and exercises denied requests and custom Operations roots.

## Promoting one Application patch through stage branches

Prepare Dev, Approval and Prod branches from a common baseline. Start
`release-line` with reviewed pins for its current Orders and shared Operator
ZIPs. Set
`activeStage: dev`, `approval` or `prod` in each branch's `schelm-repo.yaml`.
Keep each stage's Operations Environment, Facts and role assignments in its
own explicit plan. Give Orders a `render.output` of `published/orders`.
A branch can use any name. The optional `-s` selector asserts the checkout's
active stage.

Build the new Application ZIP once. Record its SHA-256 from the finished
producer artifact and make the receipt available to each stage runner.
Make a topic from the common baseline changing just
`workloads/orders/deployment.yaml` to select the exact new Package and
`workloads/orders/application.yaml` to select the intended workload version.
Keep the logical database selector `orders.database` in the Application Model.
For the example patch `3.0.1-rc.1`, set `EXPECTED_ORDERS_SHA256` to the
receipt's digest and run the following checks after each candidate merge.

```sh
set -e
: "${EXPECTED_ORDERS_SHA256:?set the producer or verified Dev digest}"

check_orders_candidate() {
    for file in workloads/orders/deployment.yaml workloads/orders/application.yaml; do
        test "$(git rev-parse "HEAD:$file")" = "$(git rev-parse "promote/orders-patch:$file")" || return 1
    done
    evidence=$(mktemp) || return 1
    if ! schelm resolve --deployment orders -s "$1" 2>"$evidence"; then
        cat "$evidence" >&2
        return 1
    fi
    cat "$evidence" >&2
    grep -F "Verified application orders:3.0.1-rc.1 SHA-256 $EXPECTED_ORDERS_SHA256 (" "$evidence" > /dev/null
}

git switch verify-candidate
git merge --no-ff promote/orders-patch
check_orders_candidate dev
schelm ops validate --deployment orders -s dev
schelm render --deployment orders -s dev

git switch acceptance-line
git merge --no-ff promote/orders-patch
check_orders_candidate approval
schelm render --deployment orders -s approval
```

In the production candidate, ordinary resolve first rejects the stale
Application pin. This is a separate expected-failure check. Status `6` and
`application.version` should appear at the resolution boundary before proceeding.

```sh
git switch -c candidate/orders-production release-line
git merge --no-ff promote/orders-patch
stale_evidence=$(mktemp)
if schelm resolve --deployment orders -s prod 2>"$stale_evidence"; then
    exit 1
else
    test "$?" -eq 6
    grep -F 'application.version' "$stale_evidence"
fi
```

Update the Application pin deliberately. Verify it and the stage's unchanged
Operations pin, then commit the reviewed Application pin and render that
commit.

```sh
schelm resolve --deployment orders -s prod --write-lock
git diff --exit-code -- locks/prod/operations/shared.lock
git diff -- locks/prod/deployments/orders.lock
check_orders_candidate prod
git add locks/prod/deployments/orders.lock
git commit -m "Review Orders patch Application pin"
tested_prod_commit=$(git rev-parse HEAD)
schelm render --deployment orders -s prod
```

After accepting the exact production candidate, advance the release branch
to that commit. If the branch moved, review and check the new candidate
against the actual destination before promoting it.

```sh
git switch release-line
git merge --ff-only "$tested_prod_commit"
test "$(git rev-parse HEAD)" = "$tested_prod_commit"
```

The same finished ZIP and Model produce
`primary.dev.internal`, `primary.approval.internal` and
`primary.prod.internal` under `published/orders/<stage>/`. The stage's
assignment selects the concrete Fact. Each stage runner can start with a
clean cache. Run resolve and compare the admitted digest on that runner.
The same locator and exact version in an optional stage can admit different
bytes on two clean caches if the published bytes change. Use the retained
producer and Dev evidence to detect that before accepting a candidate.
For Prod, keep the reviewed shared Operations pin. If that pin is missing
on first setup, write and review it explicitly with
`schelm resolve --operations shared -s prod --write-lock` before updating the
Application pin. A missing or stale required pin leaves the previous render
in place.

A production fork can be the promotion destination. Bring the topic into a
checkout of the fork, keep its stage policy and Operations inputs, and review,
check and advance the production candidate there. Each command selects one
checkout. The checked output and digest evidence cover local rendering.
Use your deployment pipeline and operational checks for rollout, service
availability and data migration.

Regenerate schemas in each stage with `schelm schemas --deployment orders`
and `schelm ops schemas --deployment orders`. Generate the Operations YAML
modelines with `schelm ops ide --deployment orders --editor vscode`. Keep
stage-specific modelines with the stage-owned input files so the promoted
Application Model can keep the same blob. The
[stage selection test](../../modules/cli/src/test/groovy/io/schelm/cli/RepositorySelectionSpec.groovy),
“one stage assertion governs all targets and resolves production lock policy,”
checks the policy and assertion. The
[independent Operations qualification](../../qualification/qualify-independent-operations.py),
`exercise_stage_branches`, compares both Git blobs and the Application and
Operator digests and proofs from each successful resolve. Its
`stage-promotion.json` records those admissions, candidate commits, endpoints
and the final release branch commit. The check also follows the generated
modelines to their schemas, confirms the Prod Operations pin stays byte-identical
and replays with the patch source absent.

## Operations-only authoring

The [Operations workbench](../../modules/cli/README.md#operations-workbench)
uses the same typed file plan as render. A deployment and its registered
Operations context share the Operator's proof. To write the Prod pin directly,
run `schelm resolve --operations platform -s prod --write-lock` and review
`locks/prod/operations/platform.lock`. The workbench uses the Operator ZIP and
the stage's applicable evidence.
`ops validate` admits and completes the Operator Models and strictly checks the
effective inventory. A standalone selection checks the shared stage inventory.
With a deployment selected, validation includes its permitted fragments.
[Paired `ops inspect`](../../modules/cli/README.md#inspect-a-deployments-declared-operations)
completes both Models and reports selected declarations, inventory and assignment
evidence. The report can contain pending publications or unverified assignments.
`render` runs actual Fact binding and joint preparation and checks, then renders
the selected deployment.
`ops schemas` exports Operator authoring resources and path
associations with the same data-only boundary as full schema export.
`ops template` also links the compiled roots without initializing them before
creating an incomplete YAML outline. Editor mapping output uses the same
associations and is available by explicit request.
