# GitOps repository guide

One ScHelm invocation selects one checkout, one target and one stage.
Use `schelm-repo.yaml` to register deployments, Operations contexts and stage
policy. A deployment selects a finished Application ZIP and its concrete Model.
An Operations context selects an Operations Project and Operations Profile.
The project selects the Environment Model source and Fact files for each stage.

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
| Finished Application and Operations ZIPs | Publish from their producer builds. In these examples, place the ZIPs under `packages/` as local retrieval inputs. A deployed checkout can select a published locator instead. ScHelm verifies and unpacks the ZIPs. |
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
Use `-s` or `--stage` to select an eligible stage or confirm a configured `activeStage`.
With neither, the selected target must have one eligible stage.

All relative authored paths start at the checkout root, including paths in
nested descriptors, Operations projects and stage documents. For an Operations
context, the project file's directory is the usual `sourceRoot`. Set an
explicit root when its Operations inputs live in a different subtree.
`sourceRoot` bounds those paths. The current directory is the base for
relative paths supplied as CLI arguments such as `--checkout` and positional targets.

The examples use the reference Operations Package. Every layout can select a custom
Operations ZIP in `profiles.<profile>.package`. Its concrete Environment
and Fact Schemas determine the YAML bodies and routes. The layout, deployment
registration and pin ownership follow the same rules. Pair admission checks the
Application's required shared contracts against the selected Operations Package.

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
profiles:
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
profiles:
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
schelm resolve --deployment orders -s test
schelm render --deployment orders -s test
schelm resolve ./workloads/billing/deployment.yaml -s test
schelm render ./workloads/billing/deployment.yaml -s test
schelm ops validate --operations platform --stage test

schelm resolve --operations platform -s prod --write-lock
schelm resolve --deployment orders -s prod --write-lock
schelm resolve --deployment billing -s prod --write-lock
schelm render --deployment orders -s prod
schelm render --deployment billing -s prod
```

Review `locks/prod/operations/platform.lock` once and review
`locks/prod/deployments/orders.lock` and `locks/prod/deployments/billing.lock`
separately. Prod uses both applicable pins per deployment. Test in this
example uses local selection evidence when a pin is absent. Any applicable
pin that exists is binding. Test and Prod publish to separate directories,
such as `published/billing/test/` and `published/billing/prod/`.
See [shared Operations Package upgrades](independent-delivery.md#4-upgrade-a-shared-operations-package)
and the [two-deployment database example](database-publications.md#move-one-deployment-to-a-new-database).

### Share typed Application defaults

This variant uses the finished [`order-service` reference Package](../../examples/order/README.md).
Orders and Billing share a reservation timeout. Orders sets its own maximum
order size. Returns also uses the central `platform` Operations project, but
its catalog entry has no scope. Each deployment completes its own Application
Model and publishes to its own directory. Operations supplies physical
settings such as the database host and Kafka bootstrap servers.

For a fresh checkout, follow the [first-render build through Operations Package publication](first-render.md#build-the-cli-and-worker-packages)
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
  schelm resolve --deployment "$service" -s test
  schelm render --deployment "$service" -s test
done
schelm ops inspect --deployment billing -s test --format json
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

## Admit and promote a local release

Records API and Records Store ship together in the `records` Release Group. Records
Preview can use the same finished API Package and keep its own selection and
Model. Three catalog choices have separate owners.

| Catalog choice | What it controls | In this checkout |
| --- | --- | --- |
| Defaults Scope | Shared typed Application defaults | API and Preview share `api-inputs`. Store has `store-inputs`. Both scopes start without defaults. |
| Release Group | The shared version and exact set of member deployments | API and Store belong to `records`. |
| Operations context | Operations Package, stage inputs and Operations pins | All three deployments use the `platform` context. |

### Publish the two Application Packages once

The Application maintainers build and publish separate, finished Packages at
`0.1.0-SNAPSHOT`. With the Engine and Manifests inputs prepared as described in
the [Package authoring guide](package-authoring.md), run this from the
ScHelm repository root. Set `repository` to the absolute path of your staged
Maven repository and `checkout` to a new absolute directory. Use the same
`schelmEngineVersion` and `schelmManifestsVersion` Gradle properties as the
producer builds in that guide. Publish the reference Operations Package from
its [separate build](../../examples/reference-operator) before copying the ZIPs.

```sh
examples/reference-operator/gradlew -p examples/reference-operator \
  "-Dmaven.repo.local=$repository" publishToMavenLocal
examples/standard-applications/gradlew -p examples/standard-applications \
  "-Dmaven.repo.local=$repository" \
  :records-api:publishToMavenLocal :records-store:publishToMavenLocal

cp -R modules/cli/fixtures/records "$checkout"
mkdir "$checkout/packages"
for artifact in records-api-package records-store-package ops-package; do
  cp "$repository/io/schelm/$artifact/0.1.0-SNAPSHOT/$artifact-0.1.0-SNAPSHOT.zip" "$checkout/packages/"
done
cd "$checkout"
```

### Select one release version

The [checkout catalog](../../modules/cli/fixtures/records/schelm-repo.yaml)
registers the deployment descriptors, scopes and Operations context. The
release entry declares exactly which deployment keys must travel together.

```yaml
# schelm-repo.yaml (release entry)
releases:
  records:
    selection: releases/records.yaml
    members: [records-api, records-store]
```

The Operations team updates one `version` and the corresponding Package sources in
the registered release file. Each member needs an intrinsic Package ID and
one nonblank `location` or `module`. The catalog and release member keys must
agree exactly. With a Maven-layout repository, you can replace Store's
`location` with `module: 'io.schelm:records-store-package'` and set
`repository` on the release selection. The CLI adds the shared version to
the Maven coordinate and verifies the finished ZIP in either case.

```yaml
# releases/records.yaml
version: '0.1.0-SNAPSHOT'
members:
  records-api: {id: records-api, location: packages/records-api-package-0.1.0-SNAPSHOT.zip}
  records-store: {id: records-store, location: packages/records-store-package-0.1.0-SNAPSHOT.zip}
```

API and Store each name their Model in their own deployment descriptor.
Release member descriptors omit `applicationPackage`, `repository` and
`render.output`. Preview declares its independent `applicationPackage` even
when it selects the same API Package.

```yaml
# workloads/api/deployment.yaml
deploymentId: records-api
models: {application: workloads/api/application.yaml}
render: {defaultNamespace: records}
```

```yaml
# workloads/preview/deployment.yaml
deploymentId: records-preview
applicationPackage:
  id: records-api
  version: '0.1.0-SNAPSHOT'
  location: packages/records-api-package-0.1.0-SNAPSHOT.zip
models: {application: workloads/preview/application.yaml}
render: {defaultNamespace: records-preview}
```

### Admit the entire group and author one member

Operations can first admit its own Operations Package and validate the Test
Environment defined in [its project](../../modules/cli/fixtures/records/ops/project.yaml).
Explicit group resolve then checks both Application Packages and their
selected Operations Packages before any Application Model executes.

```sh
schelm resolve --operations platform -s test
schelm ops validate --operations platform --stage test
schelm resolve --release records -s test
```

The resolve log includes `Verified release records:0.1.0-SNAPSHOT with 2 members`
and lists each admitted Package's ID, version, archive digest and proof. This
Test policy permits locally verified selections. An applicable pin, when
present, is binding even at Test.

Use the selected member's schema and inspect commands after group resolve.
Both commands replay group admission. Schema export associates only the
selected service Model. Inspection completes only the selected deployment's
Application Model. Preview resolves and exports on its independent path.

```sh
schelm schemas --deployment records-api -s test
schelm ops inspect --deployment records-api -s test --format json > api-test.json
schelm ops inspect --deployment records-store -s test --format json > store-test.json
schelm resolve --deployment records-preview -s test
schelm schemas --deployment records-preview -s test
schelm render --deployment records-preview -s test > preview.yaml
```

The exported associations show the difference between the two views.

```yaml
# schemas/test/deployments/records-api/associations.yaml (excerpt)
files:
  releases/records.yaml: io.schelm.cli.GitOpsRelease.schema.json
  workloads/api/deployment.yaml: io.schelm.cli.GitOpsDescriptor.grouped.schema.json
  workloads/api/application.yaml: example.records.RecordsApplication.authored-input.schema.json
```

```yaml
# schemas/test/deployments/records-preview/associations.yaml (excerpt)
files:
  workloads/preview/deployment.yaml: io.schelm.cli.GitOpsDescriptor.schema.json
  workloads/preview/application.yaml: example.records.RecordsApplication.schema.json
```

The API Model omits the root `version`. ScHelm supplies it from
`releases/records.yaml#/version` before ordinary completion. Preview authors
its own root version. Both author the independent nested `connector.version`.

```yaml
# workloads/api/application.yaml
serviceName: records-api
connector: {version: '3.2.0'}
```

```yaml
# workloads/preview/application.yaml
serviceName: records-preview
connector: {version: '3.2.0'}
version: '0.1.0-SNAPSHOT'
```

Give the group member its own physical Application Model file. Schema export
rejects a file shared across deployments when either authored view manages
the root version, even if the two views could be identical. Paths that
resolve to the same file, including symlinks and hardlinks, count as shared.
A failed export preserves the previous files. Sharing a file between
identical managed views remains an authoring limitation.

### Publish the checked Test release

```sh
schelm render --release records -s test
```

The command renders both admitted pairs and publishes the complete checked
output under `published/releases/records/test`. Each Package emits its default
`application.yaml` bundle. The deployment key gives each bundle its own path.

| File in the Test directory | Kubernetes identity | ConfigMap data |
| --- | --- | --- |
| `records-api/application.yaml` | `v1` ConfigMap `records/records-api` | `applicationVersion: 0.1.0-SNAPSHOT`, `connectorVersion: 3.2.0`, `zone: records-test` |
| `records-store/application.yaml` | `v1` ConfigMap `records/records-store` | `applicationVersion: 0.1.0-SNAPSHOT`, `connectorVersion: 3.2.0`, `zone: records-test` |

Both manifests leave `metadata.namespace` absent. Both deployment descriptors
set `render.defaultNamespace: records`, so the checks use `records` as the
common fallback. The deployer must also supply `records` when applying these
unqualified manifests. An explicit `resourceNamespace` on a Records Model
becomes the namespace in that member's manifest and takes precedence over
the member default.

The group emits no stdout. It reports the stage and destination on stderr at
the default verbosity. From the checkout root, this command republishes the
same directory without status messages.

```sh
schelm -q render --release records -s test -o published/releases/records/test
```

For example, changing Store's `serviceName` to `records-api` gives both
ConfigMaps the same target identity. The next group render returns status 10,
identifies both bundle paths, and preserves the previous directory byte for
byte. Restore the Store name before continuing to Prod.

### Promote the same Application ZIPs to Prod

Carry the catalog, release selection and intended Application Models forward
with the same finished ZIP bytes. The Operations project selects a distinct
Prod Environment. The Prod checkout can also register a different Operations
context or profile. Establish the Prod Operations Package pin first and then write
the single Application-side release pin after both Prod pairs pass.

```sh
schelm resolve --operations platform -s prod --write-lock
schelm resolve --release records -s prod --write-lock
schelm ops inspect --deployment records-api -s prod --format json > api-prod.json
schelm ops inspect --deployment records-store -s prod --format json > store-prod.json
schelm render --release records -s prod
```

Review `locks/prod/operations/platform.lock` with the Operations owners and
`locks/prod/releases/records.lock` with the release selection. Compare the
`scope.application` ID, version, `archiveSha256` and `descriptorSha256` in
each member's Test and Prod report. Those values agree in this promotion.
The Test Applications report `verified-local-selection` and the Prod
Applications report `verified-lock` against the single release lock. Review
`scope.operations` in each stage independently. Here the Prod Operations Package proof
points to `locks/prod/operations/platform.lock`.

Prod publishes the same two bundle paths under `published/releases/records/prod`.
Both ConfigMaps carry the Prod Operations zone `records-prod` and the
`schelm.io/environment: prod` annotation. The Test directory and Preview
render retain their own stage and selection. The pins establish the admitted
inputs. The published files establish the checked local output. The deployer's
tooling owns application of the manifests, rollout, health and rollback.

See the [local release CLI reference](../../modules/cli/README.md#selecting-a-local-release)
for selection and lock rules. See the [render command and recovery statuses](../../modules/cli/README.md#publish-a-release).
The scenario “Records renders and publishes the complete local release” in
[RecordsReleaseJourneySpec](../../modules/cli/src/test/groovy/io/schelm/cli/RecordsReleaseJourneySpec.groovy)
uses this [checkout fixture](../../modules/cli/fixtures/records) and the
finished Packages.

### Limit a release member to dev and int

Start with a fresh copy of the Records fixture and its API, Store and
Operations ZIPs from [the build step above](#publish-the-two-application-packages-once).
From the ScHelm source root, publish the separately built Mock Package with
the same staged Maven repository and producer versions.

```sh
examples/standard-applications/gradlew -p examples/standard-applications \
  "-Dmaven.repo.local=$repository" :records-mock:publishToMavenLocal
mock_zip="$repository/io/schelm/records-mock-package/0.1.0-SNAPSHOT/records-mock-package-0.1.0-SNAPSHOT.zip"
cd "$checkout"
```

In `schelm-repo.yaml`, replace the `stages` mapping, add Mock alongside
the existing deployment entries, and extend the Records release entry.

```yaml
stages:
  dev: {production: false}
  int: {production: false}
  approval: {production: false}
  prod: {production: true}
deployments:
  records-mock:
    descriptor: workloads/mock/deployment.yaml
    operationsContext: platform
    eligibleStages: [dev, int]
releases:
  records:
    selection: releases/records.yaml
    members: [records-api, records-store, records-mock]
```

Keep the common `version: '0.1.0-SNAPSHOT'` and the API and Store entries in
`releases/records.yaml`. Add this third entry to its `members` mapping.

```yaml
members:
  records-mock:
    id: records-mock
    location: packages/records-mock-package-0.1.0-SNAPSHOT.zip
```

In `ops/project.yaml`, keep the Operations profile and replace its
`stages` mapping with these Environment Model paths.

```yaml
stages:
  dev: {environment: ops/dev.yaml}
  int: {environment: ops/int.yaml}
  approval: {environment: ops/approval.yaml}
  prod: {environment: ops/prod.yaml}
```

The fixture already supplies `ops/prod.yaml` and Mock's
`workloads/mock/application.yaml`. Add the three remaining Environment Models.

```sh
for stage in dev int approval; do
  printf 'platform: {zone: records-%s}\n' "$stage" > "ops/$stage.yaml"
done
```

Resolve and publish Prod from this cold checkout before copying in the Mock
ZIP. The catalog and release selection still declare Mock.

```sh
test ! -e "packages/${mock_zip##*/}"
schelm resolve --operations platform -s prod --write-lock
schelm resolve --release records -s prod --write-lock
schelm render --release records -s prod
schelm ops inspect --deployment records-api -s prod --format json
```

The Prod pin, inspection report and published directory contain API and Store.
Now copy the already published Mock ZIP into the checkout and publish the
other three stages.

```sh
cp "$mock_zip" packages/
for stage in dev int approval; do
  schelm resolve --release records -s "$stage" --write-lock
  schelm render --release records -s "$stage"
done
```

Dev and Int publish API, Store and Mock using the same Mock Model and ZIP.
Approval publishes API and Store because their registrations omit
`eligibleStages` and the Operations project supports Approval.

Change Mock's catalog entry to `eligibleStages: [dev]`. Keep Mock declared
in both release member lists. The ordinary Int replay now exits 6 because
its pin still includes Mock, and the previous Int publication remains intact.

```sh
schelm render --release records -s int
test -f published/releases/records/int/records-mock/application.yaml
```

After review, explicitly update the Int pin and render again.

```sh
schelm resolve --release records -s int --write-lock
schelm render --release records -s int
test ! -e published/releases/records/int/records-mock
test -f published/releases/records/dev/records-mock/application.yaml
```

The successful render replaces the Int directory with API and Store.
The Dev, Approval and Prod directories retain their previous bytes.

[RecordsReleaseJourneySpec](../../modules/cli/src/test/groovy/io/schelm/cli/RecordsReleaseJourneySpec.groovy),
“Records callable and CLI select exactly the members eligible on each Stage,”
checks the Prod pair and the identical Mock ZIP on Dev and Int. The
[extracted CLI witness](../../qualification/qualify-cli-distribution.py),
`qualify_release_eligibility`, exercises cold Prod, the stale Int pin, a
failed render, and Int replacement with byte comparisons for neighboring
stages.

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
profiles:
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
schelm ops validate --checkout /path/to/checkout --operations commerce -s test
```

The deployment identifies the context even when its descriptor sits next to
other project files. A reviewed Operations Package pin for Test would belong to
`locks/test/operations/commerce.lock`.

## Central Operations with bounded Application inputs

Central Operations owns the shared inventory. Orders may add a dedicated
Fact, replace only `pg-archive`, and supply an assignment in Dev. The
repository grants those operations. The deployment explicitly selects each
file and requests those changes.

```text
.
├── .gitignore
├── schelm-repo.yaml
├── ops/platform/
│   ├── project.yaml
│   ├── dev.yaml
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
  dev: {production: false}
applicationOperations:
  platform:
    orders:
      dev:
        sourceRoot: workloads/orders/ops-inputs
        additions: true
        replacements: true
        replaceHandles: [pg-archive]
        assignments: true
```

```yaml
# ops/platform/project.yaml
profiles:
  default:
    package: {id: reference-ops, version: 0.1.0-SNAPSHOT, location: packages/ops-package-0.1.0-SNAPSHOT.zip}
routes:
  - {suffix: .database.yaml, root: postgres}
shared:
  - {path: ops/platform/primary.database.yaml, key: pg-main}
  - {path: ops/platform/archive.database.yaml, key: pg-archive}
stages:
  dev: {environment: ops/platform/dev.yaml}
```

```yaml
# workloads/orders/deployment.yaml
deploymentId: orders
applicationPackage: {id: orders, version: 3.0.0-rc.1, location: packages/orders-package-3.0.0-rc.1.zip}
models: {application: workloads/orders/application.yaml}
render: {defaultNamespace: orders, output: published/orders}
operationsChanges:
  dev:
    fragments:
      - {path: workloads/orders/ops-inputs/dedicated.database.yaml, key: orders-dedicated}
      - {path: workloads/orders/ops-inputs/faster-archive.database.yaml, key: pg-archive, replaces: [pg-archive]}
    assignments: workloads/orders/ops-inputs/assignments.yaml
```

```yaml
# workloads/orders/ops-inputs/dedicated.database.yaml
keys: [orders.dedicated]
host: dedicated.dev.internal
port: 5432
```

```yaml
# workloads/orders/ops-inputs/faster-archive.database.yaml
keys: [orders.audit]
host: archive.fast.dev.internal
port: 5432
```

```yaml
# workloads/orders/ops-inputs/assignments.yaml
roles: {primaryRecords.audit: orders-dedicated}
```

Use the root example bodies for the Application Model and central Facts,
and `{}` for the Dev Environment. `ops/platform/` is the central
`sourceRoot`. The grant root must be disjoint from Operations source roots,
other deployments' grant roots and reserved checkout paths. A central
`sourceRoot` covering the whole checkout must be narrowed before granting an
Application subtree. Registered inputs in other scopes must also have
distinct physical files from the grant-owned inputs.

```sh
schelm resolve --deployment orders -s dev
schelm ops validate --deployment orders -s dev
schelm ops inspect --deployment orders -s dev --format json
schelm ops schemas --deployment orders -s dev
schelm render --deployment orders -s dev
schelm ops validate --operations platform -s dev
```

Inspection reports the effective Orders inventory for Dev, including the
granted addition `orders-dedicated`, the replacement of `pg-archive` and the
assignment of `primaryRecords.audit` to `orders-dedicated`. The deployment
render uses `dedicated.dev.internal` and `archive.fast.dev.internal`.
Standalone `ops validate --operations platform -s dev` strictly checks the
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
