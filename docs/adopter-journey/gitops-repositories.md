# GitOps repository guide

One ScHelm invocation selects one checkout, one target and one stage.
Use `schelm-repo.yaml` to register deployments, Operations contexts and stage
policy. A deployment selects a finished Application ZIP and its concrete Model.
An Operations context selects an Operations project and Operator profile. The
project supplies the Environment and lists the Fact files for its stages.

Use the finished Orders and `reference-ops` ZIPs from
[the Records walkthrough](database-publications.md#bind-the-records-supplier-twice)
for the examples below. Billing is a second deployment of the same finished
Orders Package with a separate Model, namespace and output. In your own
checkout, select the actual application and version for each deployment.

## What lives in the checkout

| Contents | Where they belong |
| --- | --- |
| Repository policy, deployment descriptors, Operations projects, Models, Fact files and assignment files | Author and track them in Git. These files select the inputs. |
| Reviewed stage pins | Generate with explicit `resolve --write-lock`, then review and track them in Git. |
| Finished Application and Operator ZIPs | Publish from their producer builds. In these examples, place the ZIPs under `packages/` as local retrieval inputs. A deployed checkout can select a published locator instead. ScHelm verifies and unpacks the ZIPs. |
| Local archive and preparation cache | Keep `.schelm/` with the checkout as generated state. See [recovering the Package cache](../contracts/package-distribution.md#recover-the-local-package-cache). |
| Generated output | This guide uses `published/<deployment>/<stage>/` for render output, `schemas/<stage>/deployments/<deployment>/` for paired schemas and `ops-schemas/<stage>/{deployments,operations}/<id>/` for Operations schemas. Keep these out of the authored input tree. |

The trees show authored files and the local ZIP sources. Ignore `/packages/`,
`/.schelm/`, `/published/`, `/schemas/` and `/ops-schemas/` in these examples.
A GitOps system can publish rendered output separately for consumption.

From the root, use `--deployment orders` or `--operations platform` to select
by name. From outside, add `--checkout /path/to/checkout`. A positional
registered descriptor, project or unambiguous directory can also select a
target. With no target, ScHelm selects `defaultDeployment` or the sole
deployment. Multiple deployments require a choice unless a default is set.
With zero deployments, `resolve` and intrinsic `ops` commands can select a
sole Operations context. `render` and top-level `schemas` require a deployment.
Use `-e` to select an eligible stage or confirm a configured `activeStage`.
With neither, the selected target must have one eligible stage.

All relative authored paths start at the checkout root, including paths in
nested descriptors, Operations projects and stage documents. For an Operations
context, the project file's directory is the usual `sourceRoot`. Set an
explicit root when its Operations inputs live in a different subtree.
`sourceRoot` bounds those paths. The current directory is the base for
relative paths supplied as CLI arguments such as `--checkout` and positional targets.

The examples use the stock Operator, but every layout can select a custom
Operator ZIP in `operatorProfiles.<profile>.package`. Its concrete Environment
and Fact Schemas determine the YAML bodies and routes. The layout, deployment
registration and pin ownership follow the same rules. Pair admission checks the
Application's required shared contracts against the selected Operator.

## One deployment at the checkout root

Omit both catalog maps to register `schelm.yaml` and the Operations context
`default` from `ops.schelm.yaml`. The sole deployment is `orders` and Test is
its sole stage.

```text
.
├── .gitignore
├── schelm-repo.yaml
├── schelm.yaml
├── ops.schelm.yaml
├── models/
│   └── orders.yaml
├── ops/
│   ├── test.yaml
│   ├── primary.database.yaml
│   └── archive.database.yaml
└── packages/
    ├── orders-package-3.0.0-rc.1.zip
    └── ops-package-0.1.0-SNAPSHOT.zip
```

```yaml
# schelm-repo.yaml
stages:
  test: {production: false}
```

```yaml
# schelm.yaml
deploymentId: orders
applicationPackage: {id: orders, version: 3.0.0-rc.1, location: packages/orders-package-3.0.0-rc.1.zip}
models: {application: models/orders.yaml}
render: {defaultNamespace: orders, output: published/orders}
```

```yaml
# ops.schelm.yaml
operatorProfiles:
  default:
    package: {id: reference-ops, version: 0.1.0-SNAPSHOT, location: packages/ops-package-0.1.0-SNAPSHOT.zip}
shared:
  - {path: ops/primary.database.yaml, key: pg-main}
  - {path: ops/archive.database.yaml, key: pg-archive}
stages:
  test: {environment: ops/test.yaml}
```

```yaml
# models/orders.yaml
name: orders
version: 3.0.0-rc.1
records: {publicationKey: orders.audit}
primaryRecords: {publicationKey: platform.database}
```

```yaml
# ops/primary.database.yaml
keys: [platform.database]
host: primary.test.internal
port: 5432
```

```yaml
# ops/archive.database.yaml
keys: [orders.audit]
host: archive.test.internal
port: 5432
```

Use `{}` for `ops/test.yaml`. These same Model and Fact bodies are reused in
the following layouts at the paths shown in each tree.

```sh
schelm resolve
schelm render
schelm ops validate --operations default
```

The ConfigMap at `published/orders/test/application.yaml` uses
`primary.test.internal` and `archive.test.internal`. The
[repository selection example](../../modules/cli/src/test/groovy/io/schelm/cli/RepositorySelectionSpec.groovy)
“a small repository selects its deployment and can explicitly select its
Operations context” checks the root selectors. The archived
[`exercise_stock_records` check](../../qualification/qualify-independent-operations.py)
renders the same two Records roles from stock Operations YAML.

## Central Operations shared by two deployments

Both deployments select `platform`. The central project groups PostgreSQL
Facts together and declares two stages. The Production fragment replaces
the primary Fact for that stage. Billing has its own registered descriptor
and Model. Its Model uses the same keys as Orders and sets `name: billing`.

```text
.
├── .gitignore
├── schelm-repo.yaml
├── ops/platform/
│   ├── project.yaml
│   ├── test.yaml
│   ├── prod.yaml
│   └── databases/
│       ├── primary.database.yaml
│       ├── primary-prod.database.yaml
│       └── archive.database.yaml
├── workloads/
│   ├── orders/
│   │   ├── deployment.yaml
│   │   └── application.yaml
│   └── billing/
│       ├── deployment.yaml
│       └── application.yaml
└── packages/
    ├── orders-package-3.0.0-rc.1.zip
    └── ops-package-0.1.0-SNAPSHOT.zip
```

```yaml
# schelm-repo.yaml
deployments:
  orders: {descriptor: workloads/orders/deployment.yaml, operationsContext: platform}
  billing: {descriptor: workloads/billing/deployment.yaml, operationsContext: platform}
operationsProjects:
  platform: {project: ops/platform/project.yaml}
stages:
  test: {production: false}
  prod: {production: true}
```

```yaml
# ops/platform/project.yaml
operatorProfiles:
  default:
    package: {id: reference-ops, version: 0.1.0-SNAPSHOT, location: packages/ops-package-0.1.0-SNAPSHOT.zip}
shared:
  - {path: ops/platform/databases/primary.database.yaml, key: pg-main}
  - {path: ops/platform/databases/archive.database.yaml, key: pg-archive}
stages:
  test: {environment: ops/platform/test.yaml}
  prod:
    environment: ops/platform/prod.yaml
    fragments:
      - {path: ops/platform/databases/primary-prod.database.yaml, key: pg-main, replaces: [pg-main]}
```

```yaml
# workloads/orders/deployment.yaml
deploymentId: orders
applicationPackage: {id: orders, version: 3.0.0-rc.1, location: packages/orders-package-3.0.0-rc.1.zip}
models: {application: workloads/orders/application.yaml}
render: {defaultNamespace: orders, output: published/orders}
```

```yaml
# workloads/billing/deployment.yaml
deploymentId: billing
applicationPackage: {id: orders, version: 3.0.0-rc.1, location: packages/orders-package-3.0.0-rc.1.zip}
models: {application: workloads/billing/application.yaml}
render: {defaultNamespace: billing, output: published/billing}
```

```yaml
# ops/platform/databases/primary-prod.database.yaml
keys: [platform.database]
host: primary.prod.internal
port: 5432
```

Both Environment files contain `{}`. Select the deployment and stage
explicitly. You can set `defaultDeployment: orders` to make Orders the
implicit target here.

```sh
schelm resolve --deployment orders -e test
schelm render --deployment orders -e test
schelm resolve ./workloads/billing/deployment.yaml -e test
schelm render ./workloads/billing/deployment.yaml -e test
schelm ops validate --operations platform -e test

schelm resolve --operations platform -e prod --write-lock
schelm resolve --deployment orders -e prod --write-lock
schelm resolve --deployment billing -e prod --write-lock
schelm render --deployment orders -e prod
schelm render --deployment billing -e prod
```

Review `locks/prod/operations/platform.lock` once and review
`locks/prod/deployments/orders.lock` and `locks/prod/deployments/billing.lock`
separately. Prod uses both applicable pins per deployment. Test in this
example uses local selection evidence when a pin is absent. Any applicable
pin that exists is binding. Test and Prod publish to separate directories,
such as `published/billing/test/` and `published/billing/prod/`.
See [shared Operator upgrades](independent-delivery.md#4-upgrade-a-shared-operator)
and the [two-deployment database example](database-publications.md#move-one-deployment-to-a-new-database).

### Share typed Application defaults

This variant uses the finished [`order-service` reference Package](../../examples/order/README.md).
Orders and Billing share a reservation timeout. Orders sets its own maximum
order size. Returns also uses the central `platform` Operations project, but
its catalog entry has no scope. Each deployment completes its own Application
Model and publishes to its own directory. The Operator still supplies physical
settings such as the database host and Kafka bootstrap servers.

For a fresh checkout, follow the [first-render build through Operator publication](first-render.md#build-the-cli-and-worker-packages)
and run `./examples/order/gradlew -p examples/order "$repo" :order-package:publishToMavenLocal`
in the same shell. Put `order-package-0.1.0-SNAPSHOT.zip` and
`ops-package-0.1.0-SNAPSHOT.zip` from the staged repository in `packages/`.
Use [`modules/cli/fixtures/order/ops.schelm.yaml`](../../modules/cli/fixtures/order/ops.schelm.yaml)
at the checkout root and copy `test.environment.groovy` and `prod.yaml` from
[`examples/gitops/environment-model/models/`](../../examples/gitops/environment-model/models/)
into `models/`. Write this catalog and create the three registered descriptors
and Models.

```yaml
# schelm-repo.yaml
deployments:
  orders: {descriptor: workloads/orders/deployment.yaml, operationsContext: platform, scope: commerce}
  billing: {descriptor: workloads/billing/deployment.yaml, operationsContext: platform, scope: commerce}
  returns: {descriptor: workloads/returns/deployment.yaml, operationsContext: platform}
operationsProjects:
  platform: {project: ops.schelm.yaml}
scopes:
  commerce: {defaults: defaults/commerce.yaml}
stages:
  test: {production: false}
  prod: {production: true}
```

```yaml
# workloads/orders/deployment.yaml
deploymentId: orders
applicationPackage: {id: order-service, version: 0.1.0-SNAPSHOT, location: packages/order-package-0.1.0-SNAPSHOT.zip}
models: {application: workloads/orders/application.yaml}
render: {defaultNamespace: orders, output: published/orders}
```

For `workloads/billing/deployment.yaml` and `workloads/returns/deployment.yaml`,
use the same descriptor with `billing` or `returns` in the deployment ID,
Model path, namespace and output path. Use these authored YAML bodies.

```yaml
# defaults/commerce.yaml
config: {reservationTimeout: PT30S, maximumOrderSize: 100}
```

```yaml
# workloads/orders/application.yaml
version: '1.4.2'
workload: {replicas: 2}
config: {maximumOrderSize: 120}
```

```yaml
# workloads/billing/application.yaml
version: '1.4.2'
workload: {replicas: 2}
```

```yaml
# workloads/returns/application.yaml
version: '1.4.2'
workload: {replicas: 2}
config: {reservationTimeout: PT20S, maximumOrderSize: 80}
```

From the checkout root, resolve and render each deployment in Test. The
commands use the `schelm` launcher from the [installed CLI archive](build-cli.md#install-the-schelm-command).
If you built only the JAR, replace `schelm` with
`java -jar /absolute/path/to/schelm-cli.jar`. The Test and Prod pin policies
above also apply to this variant.

```sh
for service in orders billing returns; do
  schelm resolve --deployment "$service" -e test
  schelm render --deployment "$service" -e test
done
schelm ops inspect --deployment billing -e test --format json
```

Under `scope.application`, Billing's report shows these selected inputs.
Orders has the same scope lineage with `workloads/orders/application.yaml`.
Returns shows `unscoped` and an empty lineage.

```json
{
  "modelFile": "workloads/billing/application.yaml",
  "defaultsMode": "active",
  "scopeLineage": [{"id": "commerce", "defaultsFile": "defaults/commerce.yaml"}]
}
```

Edit `reservationTimeout` in `defaults/commerce.yaml` from `PT30S` to `PT45S`
and render again. Then edit `maximumOrderSize` from `120` to `150` in
`workloads/orders/application.yaml` and render again. In
`published/<deployment>/test/application.yaml`, the rendered ConfigMap's
embedded Spring configuration has the following `order.reservation-timeout`
and `order.maximum-order-size` values.

| Deployment | Initial | After the shared timeout edit | After the Orders-only maximum edit |
| --- | --- | --- | --- |
| Orders | `PT30S`, `120` | `PT45S`, `120` | `PT45S`, `150` |
| Billing | `PT30S`, `100` | `PT45S`, `100` | `PT45S`, `100` |
| Returns | `PT20S`, `80` | `PT20S`, `80` | `PT20S`, `80` |

ScHelm folds typed KlumAST Templates and then completes the concrete Order
Model. In this Schema, the `config` child holds a required duration and
integer. Billing can omit the entire child because the recipe supplies it.
Orders supplies only the integer, so its timeout still comes from the recipe.
An explicitly authored empty string, `false`, `0` or `null` is a supplied
value whose admission and effect depend on the target field and its
validation. The `OrderConfig` example has no collection fields. On other
Schemas, collection addition and replacement follow the declared KlumAST
field rules. These typed operations differ from a Helm-style YAML merge.

Scoped defaults run at render and inspect time. `schelm schemas` exports the
ordinary completed-Model schema, so an editor can still flag Billing's omitted
`config`. See [the CLI reference for folding and editor support](../../modules/cli/README.md#fold-application-defaults)
and “share an Order timeout and isolate a service override across three
deployments” in [the executable example](../../modules/cli/src/test/groovy/io/schelm/cli/ExecutableJarSpec.groovy).
The test compares the full published files for unaffected deployments and
checks that the Orders edit leaves the shared defaults file intact.

## Team-owned Operations alongside a deployment

Here Commerce owns its Orders deployment and its Operations project. The
catalog explicitly names the project, profile and source root. The root is
also the project directory, so you can omit `sourceRoot` in this layout.

```text
.
├── .gitignore
├── schelm-repo.yaml
├── teams/commerce/
│   ├── deployment.yaml
│   ├── application.yaml
│   └── ops/
│       ├── project.yaml
│       ├── test.yaml
│       ├── primary.database.yaml
│       └── archive.database.yaml
└── packages/
    ├── orders-package-3.0.0-rc.1.zip
    └── ops-package-0.1.0-SNAPSHOT.zip
```

```yaml
# schelm-repo.yaml
deployments:
  orders: {descriptor: teams/commerce/deployment.yaml, operationsContext: commerce}
operationsProjects:
  commerce: {project: teams/commerce/ops/project.yaml, profile: team, sourceRoot: teams/commerce/ops}
stages:
  test: {production: false}
```

```yaml
# teams/commerce/deployment.yaml
deploymentId: orders
applicationPackage: {id: orders, version: 3.0.0-rc.1, location: packages/orders-package-3.0.0-rc.1.zip}
models: {application: teams/commerce/application.yaml}
render: {defaultNamespace: orders, output: published/orders}
```

```yaml
# teams/commerce/ops/project.yaml
operatorProfiles:
  team:
    package: {id: reference-ops, version: 0.1.0-SNAPSHOT, location: packages/ops-package-0.1.0-SNAPSHOT.zip}
shared:
  - {path: teams/commerce/ops/primary.database.yaml, key: pg-main}
  - {path: teams/commerce/ops/archive.database.yaml, key: pg-archive}
stages:
  test: {environment: teams/commerce/ops/test.yaml}
```

Use the root example bodies with an empty Test Environment. From outside
the checkout, use a descriptor path for the deployment and a named selector
for the Operations context.

```sh
schelm resolve /path/to/checkout/teams/commerce/deployment.yaml
schelm render /path/to/checkout/teams/commerce/deployment.yaml
schelm ops validate --checkout /path/to/checkout --operations commerce -e test
```

The deployment identifies the context even when its descriptor sits next to
other project files. A reviewed Operator pin for Test would belong to
`locks/test/operations/commerce.lock`.

## Central Operations with bounded Application inputs

Central Operations owns the shared inventory. Orders may add a dedicated
Fact, replace only `pg-archive`, and supply an assignment in Test. The
repository grants those operations. The deployment explicitly selects each
file and requests those changes.

```text
.
├── .gitignore
├── schelm-repo.yaml
├── ops/platform/
│   ├── project.yaml
│   ├── test.yaml
│   ├── primary.database.yaml
│   └── archive.database.yaml
├── workloads/orders/
│   ├── deployment.yaml
│   ├── application.yaml
│   └── ops-inputs/
│       ├── dedicated.database.yaml
│       ├── faster-archive.database.yaml
│       └── assignments.yaml
└── packages/
    ├── orders-package-3.0.0-rc.1.zip
    └── ops-package-0.1.0-SNAPSHOT.zip
```

```yaml
# schelm-repo.yaml
deployments:
  orders: {descriptor: workloads/orders/deployment.yaml, operationsContext: platform}
operationsProjects:
  platform: {project: ops/platform/project.yaml}
stages:
  test: {production: false}
applicationOperations:
  platform:
    orders:
      test:
        sourceRoot: workloads/orders/ops-inputs
        additions: true
        replacements: true
        replaceHandles: [pg-archive]
        assignments: true
```

```yaml
# ops/platform/project.yaml
operatorProfiles:
  default:
    package: {id: reference-ops, version: 0.1.0-SNAPSHOT, location: packages/ops-package-0.1.0-SNAPSHOT.zip}
routes:
  - {suffix: .database.yaml, root: postgres}
shared:
  - {path: ops/platform/primary.database.yaml, key: pg-main}
  - {path: ops/platform/archive.database.yaml, key: pg-archive}
stages:
  test: {environment: ops/platform/test.yaml}
```

```yaml
# workloads/orders/deployment.yaml
deploymentId: orders
applicationPackage: {id: orders, version: 3.0.0-rc.1, location: packages/orders-package-3.0.0-rc.1.zip}
models: {application: workloads/orders/application.yaml}
render: {defaultNamespace: orders, output: published/orders}
operationsChanges:
  test:
    fragments:
      - {path: workloads/orders/ops-inputs/dedicated.database.yaml, key: orders-dedicated}
      - {path: workloads/orders/ops-inputs/faster-archive.database.yaml, key: pg-archive, replaces: [pg-archive]}
    assignments: workloads/orders/ops-inputs/assignments.yaml
```

```yaml
# workloads/orders/ops-inputs/dedicated.database.yaml
keys: [orders.dedicated]
host: dedicated.test.internal
port: 5432
```

```yaml
# workloads/orders/ops-inputs/faster-archive.database.yaml
keys: [orders.audit]
host: archive.fast.test.internal
port: 5432
```

```yaml
# workloads/orders/ops-inputs/assignments.yaml
roles: {primaryRecords.audit: orders-dedicated}
```

Use the root example bodies for the Application Model and central Facts,
and `{}` for the Test Environment. `ops/platform/` is the central
`sourceRoot`. The grant root must be disjoint from Operations source roots,
other deployments' grant roots and reserved checkout paths. A central
`sourceRoot` covering the whole checkout must be narrowed before granting an
Application subtree. Registered inputs in other scopes must also have
distinct physical files from the grant-owned inputs.

```sh
schelm resolve --deployment orders -e test
schelm ops validate --deployment orders -e test
schelm ops inspect --deployment orders -e test --format json
schelm ops schemas --deployment orders -e test
schelm render --deployment orders -e test
schelm ops validate --operations platform -e test
```

Inspection reports the effective Orders inventory for Test, including the
granted addition `orders-dedicated`, the replacement of `pg-archive` and the
assignment of `primaryRecords.audit` to `orders-dedicated`. The deployment
render uses `dedicated.test.internal` and `archive.fast.test.internal`.
Standalone `ops validate --operations platform -e test` strictly checks the
shared inventory, including the original archive. The archived
[`exercise_mixed_stock` check](../../qualification/qualify-independent-operations.py)
asserts the declared evidence and both rendered endpoints, and checks the
standalone scope. The [repository selection example](../../modules/cli/src/test/groovy/io/schelm/cli/RepositorySelectionSpec.groovy)
“a deployment uses its repository grant and standalone Operations uses the
shared plan” checks the effective inputs in both selections. See
[the grants contract](../contracts/independent-operations.md#granting-application-operations-changes)
for ownership and replacement rules.

For branch promotion and digest evidence, follow
[promoting one Application patch through stage branches](../contracts/independent-operations.md#promoting-one-application-patch-through-stage-branches).
