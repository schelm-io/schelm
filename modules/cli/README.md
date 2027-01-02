# Schelm CLI

The CLI resolves and verifies Packages, renders from pinned local archives and
exports packaged editor schemas. A Klum Schema supplies the Picocli CommandSpec.
One FromStruct call constructs the command tree before the CLI verifies the selected request and binds its handler.

## Authoring commands

The private [CLI Schema](../cli-schema/src/main/groovy/io/schelm/cli/invocation/InvocationSchema.groovy)
declares each command on the root. The field `@CliCommand RenderInvocation render`
registers the `render` verb and holds the completed request.
`CheckoutOperation.checkout` declares the named `--checkout` option for the
GitOps root. `TargetOperation.target` declares positional index zero for a
registered file or directory. The inherited `-s`/`--stage` option
selects a stage or asserts agreement with the repository's `activeStage`.
When it is omitted, the repository selection rules apply. The concrete
command declares its optional output override.

```groovy
/** Render from verified local Packages. Select --release for checked directory publication. */
@DSL
@CliPolicy(shortAliases = CliSetting.ENABLED)
class RenderInvocation extends TargetOperation {
    /** Release output is fixed at published/releases/RELEASE/STAGE. For a deployment, override render.output or use '-' for stdout. */
    String output

    @Validate
    void independentOutput() {
        assert release != null || output == null || !output.isBlank(): 'An explicit output path must not be blank'
    }
}
```

The root enables ordinary option discovery and leaves short aliases disabled.
Each command inherits the effective settings and can override them
independently. For an eligible scalar property, the generated long name keeps
the authored spelling (for example `--output`). Automatic short aliases use
the first character (`-o`). Explicit names and positionals replace generated
syntax. `CheckoutOperation.stage` explicitly declares `-s` and `--stage`. For example, `promote` declares `--to-version` for `targetVersion`.
Use `@CliSyntax(hidden = true)` to suppress the ordinary option, or
`@CliSyntax(noShortAlias = true)` to keep just its generated long name. Duplicate
names fail as the grammar is built, including during help. Collisions identify
the affected command and both declarations.

The adapter reads compiled Builder metadata for authored String, boolean and
enum fields and admitted concrete typed virtual setters. An explicit option
name or positional index on an unsupported ordinary field fails during grammar
creation unless the declaration is hidden. Virtual setters take
one YAML mapping argument and use ordinary `FromStruct` construction. CLI
Schemas use identity Struct naming and can give an individual property a
structural name with `@Struct.Name`. The
first line of compiled documentation supplies the class and option summaries.
`@CliHelp` supplies explicit terminal wording. An included `@CliScope` bundle
gets a named help section with its documented context. Root bundle options
remain available before or after a verb. The Diagnostics section uses the
shared `ToolScope` and specialized verbosity and stacktrace bindings.

`@CliOnly` rejects a supplied config member at its structural path before
combining inputs. A later argv value cannot override that rejection. Visibility
and source admission are independent. ScHelm currently supplies explicit
`SCHELM_VERBOSITY` fallback and argv, with config admission exercised using
a caller-provided mapping in the CLI tests.

`java -jar /path/to/schelm-cli.jar render --help` shows the generated options and
shared Diagnostics section. Help and version read the compiled declarations
before request construction or service binding. The
[Java host](src/main/java/io/schelm/cli/SchelmCli.java) binds the validated
`RenderInvocation` to `RenderHandler` and its render and output services.

Run the [full qualification](../../docs/agents/validation.md)
with Java 21 to build `modules/cli/build/libs/schelm-cli.jar` and prepare the Order and Worker
checkouts under `modules/cli/build/gitops`. To rebuild the executable and fixtures from this
repository root, run `./gradlew :schelm-cli:shadowJar :schelm-cli:prepareGitOpsFixtures`.

The JAR includes the published [Schelm runtime](../runtime/README.md) and
Kubernetes renderer helpers and starts with Java 21. Run it from any
working directory and select a checkout with `schelm-repo.yaml`.
Gradle Shadow merges the runtime service registrations and Groovy extension
metadata into the executable. [Shadow resource merging](https://github.com/GradleUp/shadow/tree/9.6.1/docs/configuration/merging)

The executable carries the ScHelm license at `META-INF/LICENSE`. Find external
attribution under `META-INF/third-party/`, organized by group, module and
version. Legal files carried in the original JAR retain their paths under that
JAR's filename. Versioned supplemental files document their exact upstream
sources.

```sh
java -jar /path/to/schelm-cli.jar resolve /path/to/gitops/order -s test
java -jar /path/to/schelm-cli.jar render /path/to/gitops/order --stage test
```

The checkout selects exact Application and Operations Packages by `id`, `version`
and `location`. Locations support checkout-relative paths, file URLs, direct
HTTP(S) URLs and `maven:group:artifact:version` with a repository URL. See
[Package pins and stage policy](#package-pins-and-stage-policy) for reviewed
locks and local selection evidence. Private dependencies,
Schemas, renderers and concrete targets are assembled by the producer into a
transparent ZIP with unchanged member JARs. The trusted Klum-backed root `package.yaml` names
every JAR and its exact role. Schelm verifies the whole archive digest before
bounded extraction and checks materialized JAR/text bytes on reuse; only declared
JARs become loader URLs.
See the [producer-to-consumer contract](../../docs/contracts/package-distribution.md)
and [Order](fixtures/order/schelm.yaml) / [Worker](fixtures/worker/schelm.yaml) examples.

## Selecting a checkout target and stage

See the [GitOps repository guide](../../docs/adopter-journey/gitops-repositories.md)
for complete layouts and commands for shared, team-owned and mixed inputs.

Start at the checkout root with these three documents. With both catalogs
omitted, the repository registers the root deployment and the Operations
context named `default`. The Operations Project registers its Operations
Profiles under the descriptor key `profiles`.

```yaml
# schelm-repo.yaml
stages:
  test: {production: false}
```

```yaml
# schelm.yaml
deploymentId: orders
applicationPackage: {id: application, version: '1.0', location: packages/application.zip}
models:
  application: app.yaml
```

```yaml
# ops.schelm.yaml
profiles:
  default:
    package: {id: default, version: '1.0', location: packages/default.zip}
stages:
  test: {environment: test.yaml}
```

`schelm resolve` and `schelm resolve .` select the Orders deployment and the
sole eligible stage, `test`. `schelm resolve --operations default` selects
only its Operations context and uses the pin path
`locks/test/operations/default.lock`. See the executable [repository selection
example](src/test/groovy/io/schelm/cli/RepositorySelectionSpec.groovy),
“a small repository selects its deployment and can explicitly select its
Operations context.”

The repository can register arbitrary descriptor and project paths in
`deployments` and `operationsProjects`. Each deployment registration binds a
descriptor to an Operations context. The deployment ID must match the catalog
key. An Operations context can specify a profile and a source root for its
explicit Model paths. The source root defaults to the project file's directory.
Both catalog maps must be supplied together. A checkout with only Operations
uses `deployments: {}`.

| Selection | Behavior |
| --- | --- |
| `[TARGET]` | Select a registered descriptor, Operations project or containing directory. The checkout root supplies context and uses the default selection rules. |
| `--deployment NAME` or `--operations NAME` | Select by catalog key. Use `--checkout DIR` to supply a root from outside the checkout. |
| `--release NAME` | Select a registered release group for `resolve` or `render`. |
| No target | Use `defaultDeployment` or the sole deployment. Multiple deployments need a selection. With zero deployments, `resolve` and intrinsic `ops` commands can select the sole Operations context. |
| `-s STAGE` or `--stage STAGE` | Select an eligible repository stage with Operations support for the selected target. If `activeStage` is set, the explicit value must agree with it. With no option, use `activeStage` or the sole eligible stage. Multiple eligible stages without a default require an explicit choice. |

A Stage selects the repository policy and the relevant Operations inputs.
Those inputs construct the Environment Model. The Kubernetes ownership
annotation `schelm.io/environment` carries the selected stage name.
An explicit `eligibleStages` list on a deployment allows only those configured
stages. Supply at least one stage and list it once. Omitting the list allows
every configured stage that its Operations context supports. Intrinsic
`ops` commands selected with `--deployment` use that deployment's eligibility
and Operations grant. Explicit `--operations` uses that context's stage
support. Stage selection is independent of branch and directory names.

`render` accepts a deployment or an explicit release. Top-level `schemas`
requires a deployment. All checkout commands use the same discovery rules.
A positional target or the current directory
anchors discovery at the nearest Git worktree root. A source export uses the
nearest directory containing `schelm-repo.yaml`. Use an explicit `.` from a
registered child directory to select that directory. A positional path and
a named selector are mutually exclusive. When a directory matches several
eligible targets, supply a file path or a name.

Authored relative paths use the checkout root. Positional paths and explicit
`--checkout` and `--output` paths use the caller's working directory. Local
inputs must stay inside the checkout and within the selected scope, including
through filesystem aliases.

For Application-owned Facts or role assignments, see
[granting Application Operations changes](../../docs/contracts/independent-operations.md#granting-application-operations-changes).

### Selecting a local release

Register the release group, its selection file and exact nonempty set of deployments
in `schelm-repo.yaml`. Each member can belong to one group. Defaults Scopes and
Operations contexts are selected independently. Follow the
[Records API, Store and Preview journey](../../docs/adopter-journey/gitops-repositories.md#admit-and-promote-a-local-release)
for a complete checkout and its executable example.

The selection file declares a shared literal `version`. Under `members`, each
registered deployment key has its intrinsic Package `id` and one nonblank
`module` or `location`. A `module` of `group:artifact` expands to
`maven:group:artifact:<version>` using the release's `repository`. Explicit
Maven coordinates must agree with the release version. Locations also accept
checkout-relative ZIP paths and absolute `file:`, HTTP and HTTPS URLs.

Release member descriptors declare YAML Application inputs. Omit
`applicationPackage`, `repository` and `render.output` from these descriptors.
Use the release pin for those Applications. An independent deployment must
declare its own Application Package selection.

| Command | Selection |
| --- | --- |
| `schelm resolve --release records -s test` | Admits the complete release group with each member's selected Operations Package. |
| `schelm render --release records -s test` | Replays admission, renders and checks the members, and publishes one complete release directory. |
| `schelm render` with a release member selected | Asks for `render --release records`. This applies to deployment names, positional paths, defaults and sole deployments. |
| `schelm resolve` with a member as the default or sole deployment | Asks for explicit release resolve. |
| `schelm resolve releases/records.yaml` | Asks for `resolve --release records`. |
| `schelm schemas --deployment records-api -s test` | Replays the complete release and exports the selected member's authoring view. A registered descriptor path can select the same member. |
| `schelm ops inspect --deployment records-store -s test` | Replays the complete release and inspects the selected deployment. |
| `schelm ops validate --operations platform -s test` | Uses the Operations Package and intrinsic Stage inputs. |
| `schelm resolve --deployment records-preview -s test` | Admits the independent deployment's Application and Operations Packages. |

The release selection declares exactly the same members as the catalog.
ScHelm filters that list by `eligibleStages` before acquiring any Packages.
At least one member must remain, and every remaining member's Operations
context must support the stage. A missing or invalid eligible Package fails
the whole operation. Selected-member schemas and inspection replay the
complete effective release on that stage.
Use the configured `activeStage` or the sole eligible stage when omitting
`-s`. Use `--release` explicitly when starting from a release selection
file or its directory.

### Resolving and pinning a release

Group resolve verifies every finished Application Package and its selected
Operations Package before returning a result. It can run before the Models are authored. The log
includes per-member Package IDs, versions, archive digests and proof sources.
Java callers can get the complete `ReleaseAdmission` from
`GitOpsRenderer.resolveScope`.

An explicit `resolve --release <release> -s <stage> --write-lock` writes one
Application-side pin under `locks/<stage>/releases/`. The pin records the
stage, release version, and `members.<deployment>.id` and
`members.<deployment>.sha256` for every eligible member on the Stage. Operations teams use
separate context pins under `locks/<stage>/operations/`. Establish all
applicable Operations Package pins before writing a production group pin. A present
pin is binding in optional stages too.

Review the group lock with the catalog and release selection. An explicit
write can replace an old member set or release version after all pairs pass.
An Application ID and version already covered by that pin keeps its digest
when you move its ZIP or rename its deployment. A repeat write that needs no
change preserves the reviewed bytes. After a selection or admission failure,
the existing reviewed file stays in place.

One release supports up to eight members and caps total inner JAR verification
at 768 MiB and 98,304 entries. The original per-archive and per-pair limits
apply to every pair. Members using the same Operations context share its
verification work. Each pair gets its own class, contract and grant checks.

### Inspecting one release member

The release supplies the inherited Application `version`. Omit this root
key from the member YAML and from every selected defaults file. An explicit
key fails with status `5` even when it repeats the release value or contains
`null`. Nested version fields belong to their own Models. Independent
deployments author their root Application version.

After it admits all pairs, `ops inspect --deployment <member> --format json`
opens the selected deployment's Models. The report's `scope.release` gives
the selected member, complete admitted member set and release version source.
The `scope.application` and `scope.operations` entries give actual identities
and proof paths for the selected pair.

### Authoring one release member

Run group resolve first and then choose a member with `--deployment` or its
registered descriptor path. The export includes original Package schemas,
a managed authored-input view for the selected service, and file associations
in `schemas/<stage>/deployments/<deployment>/associations.yaml`. The managed
view rejects the explicit root `version` and preserves nested requirements.
Independent deployments use their original service schema.

The same associations select the grouped or independent checkout descriptor
schema and map the registered release selection for a member. The release
schema checks the shape of the member choices. Runtime selection enforces
the exact membership declared in the separate catalog.

Map each YAML file to the resource listed in its association file. Use a
stage-specific export when mapping another stage. Across deployments a
managed Application Model must have its own physical file, even when two
views could be identical. The alias check includes symlinks and hardlinks.
A conflicting export reports the paths and preserves the previous files.
Identical managed views cannot share a file in the current authoring flow.

Defaults need a Template schema and have no service schema association. The
managed service view still shows requirements that a recipe may supply
during completion.

### Grouping deployments with scopes

Add a `scope` to a deployment registration to place it in an explicitly
named group. Give a scope a `parent` to place it below another group. This
catalogue uses the reference Orders deployment and Operations project.

```yaml
# schelm-repo.yaml
stages:
  test: {production: false}
operationsProjects:
  default: {project: ops.schelm.yaml}
deployments:
  acme-order: {descriptor: schelm.yaml, operationsContext: default, scope: orders}
scopes:
  fulfillment: {}
  orders: {parent: fulfillment}
```

```sh
schelm resolve --deployment acme-order
schelm render --deployment acme-order --output -
schelm ops inspect --deployment acme-order --format json
```

The selected lineage is `fulfillment`, then `orders`. Both groups omit a
defaults file, so the existing YAML or Groovy Application Model completes
as usual. The rendered YAML and inspection assessment are identical to the
same deployment without membership. Scopes may have separate roots, and
deployments may omit membership. Only the catalogue defines these relationships.
The text report shows `Application scope  grouping-only · fulfillment → orders`.
JSON reports the same selection in `scope.application`. Its `defaultsMode` is
`unscoped`, `grouping-only` or `active`, and `scopeLineage` lists the scope IDs
from broad to narrow with each checkout-relative `defaultsFile` or `null`.

A scope can declare a checkout-relative file with
`fulfillment: {defaults: defaults/fulfillment.yaml}`. The file must exist
and use its own checkout location. Separate deployments can share a file,
but a selected lineage may reference each physical file only once.
Publication protects these sources across deployments.

A defaults file must be outside known schema, lock and configured render
publication paths, including staging and backup directories. For example,
when `render.output` is `published`, a defaults declaration for
`published/.test.schelm-staging/defaults.yaml` makes even `resolve` fail at
selection. The diagnostic names the declaration and the staging directory,
and the file stays in place. See “selection rejects defaults within the
publication footprint before resolve” in the [executable examples](src/test/groovy/io/schelm/cli/ExecutableJarSpec.groovy).

With the `defaults` declaration above and a file containing `{}`, `resolve`
and `ops validate` still work. `render` and `ops inspect` read the selected
defaults and Application sources as YAML mappings. For example,
`options: {format: json, format: text}` in a selected source causes both
commands to return MODEL (5) with the source, declaration and parser position.
Invalid YAML syntax also returns MODEL (5), including in the same Application
file with no defaults selected. A missing or unreadable source returns INPUT
(4). These failures leave stdout empty and preserve existing output.
See “render and inspect preserve the failure phase” in the
[executable examples](src/test/groovy/io/schelm/cli/ExecutableJarSpec.groovy).

With defaults selected, a readable source in another format also returns
MODEL (5). The [Operations inspection tests](src/test/groovy/io/schelm/cli/OperationsInspectionSpec.groovy)
cover a Groovy Model with and without selected defaults.

#### Fold Application defaults

A selected file containing `{}` is an empty defaults recipe. With multiple
selected files, ScHelm folds them from broad to narrow for the concrete
Application Schema. For example, the `fulfillment` scope can select
`fulfillment.yaml` and its child `orders` can select `orders.yml`:

```yaml
scopes:
  fulfillment: {defaults: fulfillment.yaml}
  orders: {parent: fulfillment, defaults: orders.yml}
```

In `fulfillment.yaml`, set `records: {label: common}`. In `orders.yml`, set
`records: {label: team}`. With `version: "1"` in the service YAML, Render and
Inspect complete the Application with records labeled `team` and version `1`.
Keep the Application version in the service YAML. See “fold fulfillment and
Orders defaults before completing the Application” in the [executable example](src/test/groovy/io/schelm/cli/OperationsInspectionSpec.groovy).

The [GitOps repository guide](../../docs/adopter-journey/gitops-repositories.md#share-typed-application-defaults)
shows a shared edit flowing to Orders and Billing, an Orders-only override,
and a Returns deployment outside the scope. See “share an Order timeout and
isolate a service override across three deployments” in the
[published-Package example](src/test/groovy/io/schelm/cli/ExecutableJarSpec.groovy).

The selected Package must supply an Application root and its Schema hierarchy
compiled with KlumAST 4.3.0-rc.2. The scoped loader reserves each declared data
LINK's native name and explicit alias in the defaults and service YAML. This
also covers omitted optional data and LINKs excluded from ordinary Struct
input. An Application hierarchy using `@Struct.Naming(KEBAB_CASE)` must give
each declared LINK an explicit `@Struct.Name`. For example,
`@Struct.Name("deployment-catalog")` reserves both `deployment-catalog` and
the LINK's native field name. Choose aliases that are distinct from other
potential root writers. The loader rejects an alias when it cannot rule out a
collision, including with a profile-derived name. Conflicting profiles, unsupported protocol
versions and missing LINK associations return MODEL (5) before evaluating
authored commands. Keys inside `@Struct.RawData` values remain payload. The
[“grouping-only membership leaves Application completion and assessment unchanged” example](src/test/groovy/io/schelm/cli/OperationsInspectionSpec.groovy)
covers an empty recipe followed by rejection of `catalog-source: null` at
the root of the defaults file.

This reservation check reads the RC.2 generated-only Builder contract. A
change to the KlumAST dependency requires qualifying that contract again.
[Engine #177](https://github.com/schelm-io/schelm/issues/177) tracks replacing
this reader with qualified KlumAST metadata from
[KlumAST #1115](https://github.com/klum-dsl/klum-ast/issues/1115).

#### Editor support for scoped defaults

`schelm schemas` associates independent service YAML with the original complete
Model schema. For a release member it associates the service YAML with the
[managed authoring view](#authoring-one-release-member). A selected defaults
source needs Template-specific schema metadata and gets no association. A
required field supplied by a defaults recipe may still appear as missing in
the editor.
See “warn about scoped editor limits while preserving original schema export”
in the [executable schema export example](src/test/groovy/io/schelm/cli/SchemaExportSpec.groovy).

The runtime-first delivery has two editor follow-ups. [Engine #178](https://github.com/schelm-io/schelm/issues/178)
tracks Template-specific schemas and file associations pending the qualified
[KlumAST #1238 capability](https://github.com/klum-dsl/klum-ast/issues/1238)
on the 4.4 line. [Engine #179](https://github.com/schelm-io/schelm/issues/179)
tracks the contextual service Model view for host and defaults inputs.

### Package pins and stage policy

Production requires a reviewed pin for each Package used by the command.
Other stages default to `optional` and can set `lock: required`. An applicable
lock is binding whenever present. The default `lockDirectory` is `locks`.
The [stage-branch recipe](../../docs/contracts/independent-operations.md#promoting-one-application-patch-through-stage-branches)
uses these policies to promote one finished Application patch across three stages.

| Package | Checkout-relative pin |
| --- | --- |
| Independent Application | `locks/<stage>/deployments/<deployment>.lock` |
| Release Applications | `locks/<stage>/releases/<release>.lock` |
| Operations Package | `locks/<stage>/operations/<context>.lock`, shared by deployments using that context |

In the Order checkout, Test can resolve both exact selections and export schemas
using local evidence. Prod first needs the shared Operations Package pin and then the
`acme-order` Application pin.

```sh
schelm resolve ./gitops -s test
schelm schemas ./gitops -s test

schelm resolve --checkout ./gitops --operations default -s prod --write-lock
schelm resolve ./gitops -s prod --write-lock
schelm schemas ./gitops -s prod
```

The Prod writes create `locks/prod/operations/default.lock` and
`locks/prod/deployments/acme-order.lock`. The Application write verifies the
Operations Package pin and the pair. Review and commit the pins with the selected inputs.
The [executable specification](src/test/groovy/io/schelm/cli/SchemaExportSpec.groovy)
covers “test resolves with local evidence while production uses two reviewed
pins,” including the failure before the first required write.

Ordinary `resolve` leaves reviewed files alone and records missing optional
evidence in the generated cache. Its stderr summary reports the effective
policy, each admitted archive digest and its proof. For a version upgrade with
an existing pin, run the role's explicit write after editing the selection.
`--write-lock` preserves the digest for an unchanged Package kind, ID and
version. Changed bytes at the same selection fail with the expected and actual
digests. Publish and select a new version for new bytes.

`render`, `schemas` and `ops` replay verified local ZIPs. They can rebuild
prepared trees and require the complete ZIP for each consumed Package.
Explicit `resolve` owns retrieval and checks selected local source bytes even
with a warm cache. Warm HTTP(S) resolution can reuse a verified archive.
Missing or invalid Package evidence returns PACKAGE (6). See the
[Package distribution contract](../../docs/contracts/package-distribution.md#stage-aware-archive-admission).

`schemas` reads the verified local archives and exports the selected stage's
authoring resources and `associations.yaml` to
`schemas/<stage>/deployments/<id>/`. Associations use checkout-relative paths.
The repository, deployment and Operations project schemas ship with the
executable. Failed export preserves the previously generated files.

`render -s test` selects the named stage and completes the configured
Environment Model using the schema from the Operations Package. The stage
supplies the root key. The Application completes from its own Models and typed
inputs. The deployment can supply a
separate Fact assignment file for each stage. The runtime prepares the pair and
checks the selected assignments before rendering.

### Render output

For an independent deployment, the following output choices apply.

An explicit `--output DIRECTORY` overrides `render.output` and publishes the
completed artifact set at that exact directory. Relative arguments resolve from
the process working directory, and the destination's parent must exist.
`render.output` declares a checkout-relative base. ScHelm appends the selected
stage and creates missing parent directories. The CLI writes one completed YAML
artifact to stdout when neither destination is set. Use `--output -`, `-o -`
or `--output=-` to select this same stdout path with a configured directory.
Shared Operations inputs, reviewed locks and neighboring deployment publication
paths are protected when rendering to a directory.
See [independent Operations delivery](../../docs/contracts/independent-operations.md)
and the [exit-status catalog](../../docs/reference/exit-status.md).

Set the Worker deployment's output base in `schelm.yaml`.

```yaml
render:
  output: published-status
```

Run the directory render, then select stdout explicitly.

```sh
schelm render ./worker -s test
schelm render ./worker -s test --output -
```

The first command leaves stdout empty and writes `application.yaml` under
`worker/published-status/test/`. At the default level, stderr names deployment
`acme-worker` and stage `test`, then reports `Published 1 artifact to` followed
by the full destination path after publication succeeds. The second command
writes those same YAML bytes to stdout and leaves the published directory intact.
The [finished executable test](src/test/groovy/io/schelm/cli/CliContractExecutableSpec.groovy)
“configured directory reports publication and explicit dash selects exact stdout”
checks both commands.

Use `schelm render ./worker -s test --output ./rendered` to publish the same
artifacts directly to `./rendered`.

### Publish a release

The [Records checkout](fixtures/records) sets the common namespace fallback in
both member descriptors (`workloads/api/deployment.yaml` and
`workloads/store/deployment.yaml`).

```yaml
render:
  defaultNamespace: records
```

After resolving Records for Test, run these commands from the checkout root.
Both select the same directory.

```sh
schelm render --release records -s test
schelm -q render --release records -s test --output published/releases/records/test
```

The checked snapshot contains `records-api/application.yaml` and
`records-store/application.yaml` under `published/releases/records/test`.
Each finished member artifact keeps its content and member-relative path
under its registered deployment key. The CLI writes zero bytes to stdout.
At INFO it reports the release, stage, published artifact count and
destination on stderr. Quiet suppresses those status messages and keeps
failure diagnostics. The [finished executable test](src/test/groovy/io/schelm/cli/ReleaseRenderJourneySpec.groovy)
“publish both Records bundles to the fixed directory with empty stdout”
checks both commands. The [complete Test-to-Prod Records journey](../../docs/adopter-journey/gitops-repositories.md#admit-and-promote-a-local-release)
shows the finished inputs, stage-specific contents and independent Preview.

Release output is directory-only. The checkout reserves `published/releases`
when it registers release groups. An explicit `-o` or `--output` uses the caller's
working directory and must select the same managed destination. Blank output,
`-`, a different directory or an unsafe alias exits 3. ScHelm protects the
selected stage directory and the publisher's staging and backup siblings from
overlaps with checkout inputs and neighboring publications.

ScHelm checks resource identities across members. Kubernetes resources that
use a namespace default must share one effective default across the release.
Explicit resource namespaces take precedence. The external deployer supplies
the agreed default for unqualified resources and owns apply, rollout and
rollback. The published manifests retain their original namespace fields.

Admission and read-only output protection precede Model and Script execution.
When the destination parent is missing, ScHelm creates it after the members
and aggregate pass their checks.
Model, render and check failures leave previous output intact. A check finding
exits 10 and identifies the relevant member artifacts and documents. Resource
collisions include the group, kind, effective namespace and name. Conflicting
fallbacks include the namespace used at each location. Ordinary
publication I/O exits 11. Retirement or promotion failure exits 20 and can
leave staging and backup for inspection. Cleanup failure exits 21 after
the new directory is complete. Fatal diagnostics identify the release and stage.
After eligibility narrows and the applicable pin is updated, successful
publication replaces the selected stage directory and retires artifacts for
members that are now excluded. Other stage directories are protected.
See the [exit-status catalog](../../docs/reference/exit-status.md)
and [directory publication contract](../runtime/PUBLICATION.md) for the retained
states and visibility limits.

### Render a checked snapshot from Java

`GitOpsRenderer.render(GitOpsTarget)` returns an `ArtifactSnapshot` for both
an independent deployment and an explicit release. After resolving Records for
Test, call it with the checkout root and release selection.

```java
var request = new GitOpsTarget(root, root.toString(), null, null, null, "records", "test");
ArtifactSnapshot snapshot = GitOpsRenderer.render(request);
```

The checked snapshot contains `records-api/application.yaml` and
`records-store/application.yaml`. The call leaves directory publication to
the caller. Use `GitOpsRenderer.renderTo` for ScHelm's output handling, including
the managed release directory. The [Records release snapshot test](src/test/groovy/io/schelm/cli/ReleaseRenderJourneySpec.groovy)
“Records API and Store produce one checked snapshot from their original, separately built Packages”
checks the release snapshot and the independent Preview call.

### Diagnostics

Options can interleave with the positional target after the verb. Scalar duplicates fail.
`--help`/`-h` and `--version`/`-V` work at root and child without constructing
Models or services. Bare root is usage status 2. Argument files are disabled;
`@path` is literal and `--` ends option parsing. Commands never prompt or read stdin.

`-v`/`--verbose` combines occurrences before/after the verb: once requests DEBUG,
twice or more TRACE (`-vv` works). `-q`/`--quiet` selects ERROR and conflicts with
any verbose flag. Without these flags only, `SCHELM_VERBOSITY` accepts exactly
lowercase `error`, `info`, `debug`, `trace`; empty, padded and other tokens fail
with status 2. An argv selection bypasses that fallback. Absent fallback leaves
the Schema default INFO. Quiet suppresses render status and resolve success
notices. Failure diagnostics and requested YAML remain available. Routine
Hibernate Validator and logging provider startup and internal messages stay
quiet at every level. Their warnings and errors follow the selected level.
Add `--stacktrace` / `-st` before or after the command for
technical exception details. Ordinary failures retain the original JVM messages,
frames and causal/suppressed graph; credential-owned failures use bounded
structural details without remote/JDK messages or ancestor cause copies. DEBUG/TRACE enable these automatically; INFO/ERROR do not. Quiet and stacktrace are independent, so
`schelm -q render checkout -s test -st` still shows technical failure detail.
Use `-st` as its own token beside `-vv`; `-vvst` is rejected.

The executable uses SLF4J/Logback and a JUL bridge. Normal console output contains
level and message; DEBUG/TRACE configuration adds abbreviated logger names to
**all** console events, including INFO/WARN/ERROR. Formatting is plain UTF-8 on
stderr, without colors, timestamps or default files. Ordinary parameterized
library/Package logging remains useful; authors must keep credentials, secret
values, complete Models and unsafe dumps out of their messages. The executable suppresses JDK HTTP/JSSE wire tracing during its owned transport
initialization, including relevant settings injected through `JAVA_TOOL_OPTIONS`.
Arbitrary JVM agents, startup diagnostics and facilities initialized before the
entry point are outside that guarantee. Embedding hosts own global JVM logging
and TLS setup. The host reports failures once using controlled member/phase facts. Enabled full traces may contain
sensitive operational information. Producers must keep credentials and raw secret values out of logs and exceptions; trusted Package
authors share that responsibility. Normal INFO/ERROR operation emits controlled
summaries without automatic exception dumps. `%nopex` prevents duplicate log dumps.
See the
diagnostic policy below.

Ordinary Model/Script prints go to stderr and are not suppressed by quiet. Trusted
code owns its deliberate output; this is not a sandbox. Package/logger-specific
configuration remains a future direction without selected syntax. There is no
`--verbosity`, deployment-env import or arbitrary `--set`.

Deployment Models should carry workload Secret references (name/key), with
values supplied later by Kubernetes/deployment mechanisms such as External
Secrets. Package retrieval credentials are infrastructure inputs and must not
enter Models, Schema/converter diagnostics, Scripts or renderer bindings. ScHelm
does not import the process environment into Models. An actual need for secret
values during rendering requires a separate assessment; useful ordinary Model
diagnostics remain supported. The credential ownership contract
selects resolve-only repository-scoped HTTPS Basic with explicit env/file
references. The [production authentication contract](../../docs/contracts/repository-authentication.md)
records scope, input bounds, printable US-ASCII wire policy and diagnostic ownership.
For example, supply externally injected named variables only to resolve:

```sh
java -jar /path/to/schelm-cli.jar resolve ./gitops \
  --repository-auth-scope https://repo.example.invalid/repository/schelm/ \
  --repository-username-env SCHELM_REPO_USER \
  --repository-password-file /run/credentials/schelm-password
```

Each component accepts exactly one `-env` or `-file` reference (all four combinations).
No value belongs in argv or `schelm.yaml`. Missing/conflicting binding metadata
fails with 3; missing/invalid owned credential content fails with 4. Mounted
files are nonsymlink readable regular UTF-8 files, at most 4096 bytes including
one optional terminal LF/CRLF. Other spaces are preserved. Both components must
be nonempty printable US-ASCII; username excludes colon and password permits it.
Mount credential files outside checkout, cache and publication paths to avoid
accidental retention or interference from ScHelm-owned cleanup/publication.
Non-ASCII and controls fail explicitly without guessing or normalization.
One binding can cover both final Maven-expanded HTTPS products, with host/effective
port/segment admission and no redirect following. It must cover at least one
selected remote product; independently selected anonymous/local products get no
credential header or read. Help/version and verified warm HTTP cache need no
credential values. Rotation does not change reviewed pins or locks.

The output may be an ordinary child such as `checkout/rendered`. None of the
publisher's planned destination, staging or backup paths may select the checkout
itself, an ancestor containing it, or any part of its `.schelm` product
materialization. That technical first segment is reserved without regard to case,
including before the cache exists. The CLI checks normalized paths and filesystem
aliases before opening the publisher or evaluating inputs. A checkout at or
inside a reserved publication sibling is rejected before staging cleanup or the
generic retained-backup check. Rejected selections preserve all three paths.

Directory mode emits no successful content on stdout. Every artifact is written
at its declared relative path as strict UTF-8, without changing newlines or
reformatting content. Multiple artifacts, nested paths, arbitrary media types
and an empty snapshot are supported.

The selected directory is entirely generated output. After success it contains
exactly the new artifacts and their parent directories. All previous contents,
including manual edits and extra files/directories, are replaced. Empty output
leaves an existing empty directory. Git or the deployment system handles the
surrounding desired-state changes; Schelm keeps no file ownership inventory.

For `./rendered`, the reserved siblings are `./.rendered.schelm-staging` and
`./.rendered.schelm-backup`. At command start, old staging is removed before
rendering. A retained backup blocks a new attempt with exit 11: inspect/move/remove
it manually first. Destination/staging/backup roots must be real directories,
not symlinks/files. Cleanup unlinks descendant symlinks without following them.

Packages finish rendering and run required checks before publication. The Java
publisher also checks destinations and supports explicit `ArtifactChecks`
requests for standalone hosts; this CLI adds no check-selection DSL. Rejected or
uncheckable required checks block replacement. The whole snapshot is written to
staging before atomically renaming the old destination to backup (when present), then
atomically renaming staging to the destination and deleting the backup. Both
renames require atomic directory moves on the same local filesystem; there is
no copy-in-place fallback. Unsupported atomic moves fail with status 20.

Ordinary input/render/check/staging failures leave the previous destination
unchanged (see the catalog for status). Partial staging may remain until the next directory command.
Any I/O error from the first rename onward, including backup cleanup, is fatal
(exit **20**, or **21** after commit). Diagnostics identify the failed phase and
output state; inspect the destination, staging and backup paths locally. Useful directories remain for manual recovery; there is
no automatic rollback. In particular, the destination may be missing after the
old directory moved but promotion failed. After successful promotion, a backup-cleanup failure reports explicitly
`new destination is complete; backup remains` with exit 21. The new output is
already committed; the remaining backup can be partly cleaned. Inspect these paths before retrying, since the
next start clears staging but preserves/blocks on a retained backup.

Use one exclusive local writer and a filesystem supporting atomic directory
renames, with destination/staging/backup on the same filesystem as their parent.
Each rename exposes complete old/new output or an absent destination, never
partially written artifacts. The two-rename sequence does not guarantee continuous
reader visibility, process-crash recovery or power-loss durability. See the
[bounded publication protocol](../runtime/PUBLICATION.md).

`./gradlew :schelm-cli:checkPublishedPackages` launches the executable in a separate working directory for
both applications and Environments. It checks diagnostics for an unknown
Environment, a Package version mismatch and invalid descriptor entries. It also
checks model messages and the editor links to the bundled descriptor schema.

The Package renderer returns deferred `RenderOutput`; the runtime applies
[postprocessing and resource ownership](../runtime/POSTPROCESSING.md), forms artifacts
and runs required checks before returning `ArtifactSnapshot`. Operations must set
root `deploymentId` in `schelm.yaml`; it remains stable across Package upgrades. `YamlStdout` requires
exactly one YAML artifact and rejects multiple/empty/non-YAML results before
printing. Packages own their artifact formation and required checks; Order owns
a complete three-kind scope map and one bundle. Optional `render` descriptor
members supply check namespace and local replacement inputs. Package-owned
Scripts/helpers live as authoritative outer `render/` text, outside compiled
JARs. Only declared Script entries run; there is no directory discovery or
classpath fallback. An explicit `render.inputs` directory replaces the declared
text selection and retains its own checkout-source provenance. See the [Order guide](../../examples/order/RENDER-JOURNEY.md).
`check` uses fixed expected-output fixtures and original-schema validation for
actual test/prod CLI output, exact directory bytes versus finished artifacts
and stdout, plus complete replacement, ordinary/fatal failure, stale-staging
cleanup and stdout-policy cases. Both
CLI and target `check` need the Python validator from the validation guide.

## Declared checkout data

An Application Package can declare named, concrete typed input Schemas. Operations
selects files alongside the existing Models:

```yaml
models:
  application: models/application.yaml
  inputs:
    topicCatalog: generated/topics.json
```

Input names, types, defining JARs and source requiredness belong to the Package;
the checkout cannot select JVM classes or adapters. Each selected file is a
UTF-8 YAML (`.yaml`/`.yml`) or JSON (`.json`) mapping, decoded strictly and
constructed with the fixed trusted Klum Schema. Paths are explicit local paths
relative to the checkout root. Shared inputs can sit in the same checkout as
independently selected deployments.
Unknown names, missing required selections, missing files, invalid data and
unsupported formats fail before rendering/publication. Optional inputs may be
omitted; an omitted LINK must remain null. Null/false/zero/empty values are not
silently turned into missing data; the Schema decides admission and meaning.

The loader binds completed inputs before authored Application operations.
The Application Schema owns semantic adaptation through normal Builder helpers
or lifecycle hooks. Preparation uses the completed Application and the selected
stage Environment. An invariant catalog import needs no extra Operations command.
`schemas` exports declared input authoring resources from their exact owner JARs.
Git owns Data and Model versions. Archive pins cover the two finished Packages independently.

See the [full contract](../../docs/contracts/typed-checkout-inputs.md) and
implementation evidence.

## Promote a finished local Package

```sh
java -jar build/libs/schelm-cli.jar promote candidate.zip --to-version 1.2.0 --output release.zip
```

The candidate must intrinsically be `1.2.0-rc.N` (positive N); the output must be
a new file. Success emits JSON with the new identity and actual full-ZIP SHA-256.
See [supported promotion contract and CI journey](../../docs/contracts/package-promotion.md).

### Model validation diagnostics

Ordinary and quiet failures report useful Schema/member identities and declared
rule advice on stderr, with no automatic stack trace. For example, a nested
Supplier collection can identify `Supplier#workers[*] -> Worker#orphanCleanupCron`
and explain that a required value must be set. `[*]` is a collection declaration;
the accompanying Model number is an opaque occurrence, not an input index/key.
Inherited members also name their resolved declaring Schema type. Method targets, including validation rules,
are reported by their declared method name on the Model. Rule advice describes declarations; it does
not claim that a particular constraint caused the finding.

Scalar converter factories in the selected Package closure identified by public
`@Converter` metadata may expose bounded input-rejection
messages, including rejected values their author included. The declared factory is named
when public metadata cannot identify the field or invocation route. Direct calls
to that factory can produce the same advice; the diagnostic does not establish
that KlumAST invoked it as a converter. Other early failures retain safe
fallback advice. Keep secrets external and avoid sensitive content in authored
rejection messages. `-st`, DEBUG (`-v`) and TRACE (`-vv`) preserve the original
technical cause; these can contain additional operational/source information.
See the [diagnostic policy](README.md) for bounds,
escaping and precise disclosure rules.

### Prepared Value admission

If two Prepared View getters provide the default `String` key, ordinary CLI diagnostics
report `DUPLICATE_KEY`, the key `type/java.lang.String`, and both getter
declarations. The same diagnostics in quiet mode include the Package, preparer
and contract when a provision cannot be admitted. Fields are bounded and escaped.
Provided objects and arbitrary exception messages stay out of ordinary output.
The failure stops rendering before any output is published. See the executable
[prepared provision diagnostic example](src/test/groovy/io/schelm/cli/ModelDiagnosticsExecutableSpec.groovy)
in “ordinary CLI identifies invalid prepared provisions without exposing supplied values”.

## Invocation Schema

The internal `schelm-cli-schema` module compiles the trusted Schemas and their
KlumAST factories before the Java CLI compiles. The [KlumCLI library](../klum-cli/README.md)
reads their syntax and documentation metadata to build a fresh picocli grammar.
The invocation Schema declares the commands. ScHelm supplies diagnostics and
handler bindings. The standalone
launcher explicitly installs the KlumCLI process logging preset. Help and version use
that grammar without constructing a Model or creating services. For a command,
matched arguments and diagnostics populate one command tree. KlumCLI returns
the canonical Struct name and its typed request. For example,
`schelm render ./checkout -s test` populates
`Invocation.render` with target and stage and uses `Invocation.tool`
for diagnostics. Each request retains its owner backlink to the same Invocation.
Input provenance uses Struct pointers such as `/render/stage`,
`/tool/level` and `/tool/stacktrace`.

Checkout commands accept `-s` or `--stage` alongside `-st` or
`--stacktrace`. The Package promotion command has its own options.
The [Invocation parser tests](src/test/groovy/io/schelm/cli/invocation/InvocationCliSpec.groovy)
exercise the typed mapping and command boundaries, and the
[archive qualification](../../qualification/qualify-cli-distribution.py)
checks generated help and selection against finished Packages.

Published editor JSON Schemas come from the checkout and Package descriptor
roots. The CLI exports the repository, independent deployment, release member,
release selection and Operations Project schemas with the selected Package's
authoring resources. The compiled Invocation is used through its typed requests
and generated command grammar.

The CLI defers automatic verification only during the synchronous factory call.
Construction still runs Model validation and stores findings. Before binding a
handler, the CLI verifies the selected subtree and checks root and shared
constraints. Missing required inputs in dormant commands remain stored findings
and do not prevent the selected command from running. A failing constraint on
an explicitly supplied dormant field blocks dispatch. Current argv supplies
command-specific values only for the matched command.

```mermaid
classDiagram
    Invocation *-- ToolScope : tool
    Invocation *-- ResolveInvocation : resolve
    Invocation *-- RenderInvocation : render
    Invocation *-- SchemasInvocation : schemas
    Invocation *-- PromoteInvocation : promote
    Invocation *-- OpsInvocation : ops
    Operation --> Invocation : owner backlink
    Operation <|-- CheckoutOperation
    Operation <|-- PromoteInvocation
    CheckoutOperation <|-- OpsInvocation
    CheckoutOperation <|-- TargetOperation
    TargetOperation <|-- ResolveInvocation
    TargetOperation <|-- RenderInvocation
    TargetOperation <|-- SchemasInvocation
```

`ToolScope.stacktrace` records the explicit request. `showStacktraces()` combines
that request with the selected level, and the same policy applies before a Model
exists when parsing fails. The host binds the validated operation to a typed
handler. `GitOpsTarget` carries caller context and selectors to the same host
selection boundary used by the callable facade.

## Operations workbench

For intrinsic validation and authoring, select a deployment to use its
registered Operations plan, or select the Operations context directly. Either
selection uses the cached Operations Package ZIP. Use `ops inspect` with a deployment to
assess Application bindings against its selected Operations inventory.

With Prod registered, these commands use only the Operations Package ZIP. The validation
report identifies stage `prod` and profile `default`. The reference Operations Package
fixture reports `auditDatabase`, `database`, `messaging`, `network` and
`vault`. The test “a standalone context resolves and validates with only the
finished Operator archive” verifies this replay and the pin.

```sh
schelm resolve --checkout ./gitops --operations default -s prod --write-lock
schelm ops validate --checkout ./gitops --operations default -s prod
schelm ops schemas --checkout ./gitops --operations default -s prod
```

The test “author and validate Operations with a shared Operations pin and no
Application archive” uses that Operations Package pin with a deployment selected. Run `template` when the selected Environment YAML is missing.
Populate the generated outline before validation.

```sh
schelm ops template ./gitops -s prod
schelm ops validate ./gitops -s prod
schelm ops schemas ./gitops -s prod
schelm ops ide ./gitops -s prod --editor vscode
schelm ops ide ./gitops -s prod --editor intellij
```

Both examples are in the [executable workbench
specification](src/test/groovy/io/schelm/cli/SchemaExportSpec.groovy).

- **Validate** completes the selected Environment and its listed shared and
  stage fragments, applies its optional overlay, and verifies the effective Fact
  inventory. A successful report includes `validated: operations`, the stage,
  Operations Profile and effective [Fact inventory handles](../../CONTEXT.md#binding-vocabulary)
  under `factKeys`. The executable Order example reports `auditDatabase`,
  `database`, `messaging`, `network` and `vault`. Application inputs, role assignments,
  joint preparation and renderer output are outside this result.
- **Template** creates one **missing** YAML Model with a schema-derived field
  outline and an empty mapping. It defaults to the stage's Environment. To
  create a listed group, keyed Fact body or partial overlay instead, pass
  `--file <checkout-relative-path>` for that stage. The project plan supplies
  keyed root identities. Reusing the file in another stage requires the same
  authoring schema. Template creation reserves known render and schema output
  directories, including their staging and backup paths. Fill in the
  applicable fields before running validation.
- **Schemas** writes `ops-schemas/<stage>/deployments/<id>/` for a deployment or
  `ops-schemas/<stage>/operations/<context>/` for standalone Operations. It includes the original Operations Package schema resources,
  partial stage schema when used, and checkout-relative `associations.yaml`.
  Schema export verifies data and schema ownership, plus compiled overlay
  metadata where selected. Runtime role, factory and Model checks run under
  `ops validate`. Use the top-level `schelm schemas` for the whole deployment.
  The generated output reserves sibling staging and backup paths under the
  [directory publication contract](../runtime/PUBLICATION.md).

Run `ops schemas` before using the printed editor associations. Open the checkout
root as the workspace or project. For VS Code, review and add each printed
modeline at the top of its named YAML file. Replace an existing schema modeline
if the file already declares one. The Red Hat
YAML extension resolves the schema relative to each YAML file. A JSON project
file is listed with its schema for manual association. For IntelliJ IDEA, use
the printed **Schema file** and **File** values in
**JSON Schema Mappings** and select the draft declared by each schema. Both commands print to stdout
and leave editor settings under your control.
[Red Hat YAML modelines](https://github.com/redhat-developer/vscode-yaml#using-a-modeline)
[JetBrains JSON Schema mappings](https://www.jetbrains.com/help/idea/json.html#create-a-custom-json-schema-association)

The [executable authoring example](src/test/groovy/io/schelm/cli/SchemaExportSpec.groovy)
“author and validate Operations with a shared Operations pin and no Application
archive” covers the deployment-scoped commands. Intrinsic Operations uses
the applicable Operations Package pin or, in an optional stage without that pin,
verified local evidence for the Operations Package. Use paired `resolve` and `render` to
verify the selected Application's compatibility and exercise its bindings.

### Inspect a deployment's declared Operations

Run `schelm ops inspect [DEPLOYMENT_TARGET] [--checkout DIR] [--deployment NAME]
[-s STAGE] [--format text|json]` after resolving the Application and Operations
Packages. Select the deployment by its registered path or by name. With no
target, the checkout's default or sole deployment applies. An explicit stage
must agree with `activeStage` when configured. Inspection uses the selected
stage's grant, assignment and lock policy for one independent deployment.

From the checkout in the [Stock Records journey](../../docs/adopter-journey/database-publications.md#inspect-and-render-the-selected-stage),
pin its registered `platform` Operations context for Test and resolve the
Application to use a verified local selection.

```sh
schelm resolve --operations platform -s test --write-lock
schelm resolve --deployment orders -s test
schelm ops inspect ./schelm.yaml -s test
schelm ops inspect --deployment orders -s test --format json
```

The Model selects `orders.audit` for `records.audit` and `orders.database`
for `primaryRecords.audit`. The two roles resolve to `pg-archive` and
`pg-main`. Both formats return exit `0`.

```text
Declared scope  satisfied · 2/2 mounted roles · 2/2 Model inputs · 0 unverified assignments
  satisfied  primaryRecords.audit  io.schelm.api.PostgresFacts
    models/orders.yaml · primaryRecords.publicationKey = orders.database → pg-main · “Storage selected by this Records integration.”
  satisfied  records.audit  io.schelm.api.PostgresFacts
    models/orders.yaml · records.publicationKey = orders.audit → pg-archive · “Storage selected by this Records integration.”
…
Joint preparation and checks  unassessed
Imperative demand  unassessed
Rendering  unassessed
```

The [archived CLI qualification](../../qualification/qualify-independent-operations.py)
runs these commands with the finished Stock Records Packages and the
registered `platform` context in `exercise_stock_records`.
[“Bind two Records occurrences to stock Operations YAML”](../../qualification/fixtures/PreparationCompletenessDocumentaryTest.groovy)
asserts these two role resolutions at the callable boundary. The separate
[focused CLI test](src/test/groovy/io/schelm/cli/OperationsInspectionSpec.groovy)
“inspect admitted Orders from a finished pair and keep mixed proof and exact binding identity”
uses a synthetic fixture to verify mixed role proofs and exact digests.

The default text report shows declared roles, selected originals and their
aliases, and pending or conflicting evidence. Use the
[process exit status](../../docs/reference/exit-status.md#operations-inspection-results)
to distinguish a satisfied declared scope (`0`), a known blocker (`13`), and
partial evidence without a known blocker (`14`). All three carry a report on
stdout. A hard selection, Package or Model failure reports its phase on stderr
and leaves report stdout empty. Quiet mode still emits the report.

`--format json` emits one object with `schemaVersion: 1`. Read
`declaredSelection.status` for `satisfied`, `incomplete` or `partial`. The
`scope` records the checkout-relative selection and the selected
`operationsProfile`. Its `application` and `operations` entries carry Package IDs,
versions, archive and descriptor digests, including when there are zero declarations.
Each Package's `proof.source` is `verified-lock` or
`verified-local-selection`. The related `lockPath` is checkout-relative for a
verified lock and `null` for verified local evidence.

`bindings` and `sources` refer to entries in `occurrences` and carry the
exact compiled declaration and available member digests. Join
`resolution.handle` to `inventory.originals[].handle` within this report
to find the original, origins and aliases. `unverifiedAssignments` records
authored assignments that inspection could not check against selected
declarations. `problems` carries typed codes and context. A missing value is
`null` and an empty collection is an array. Treat unfamiliar statuses
conservatively and allow additive fields. Compare declaration and source
evidence across reports using their identity fields. Occurrence numbers are
local to each report.

In automation, capture the exit status before reading the JSON. Run this
script with `sh` and `jq` in the resolved Stock Records Test checkout above. Process the
three completed outcomes and treat other statuses as aborts. The script
returns the original `schelm` exit status to its caller.

```sh
status=0
schelm ops inspect --deployment orders -s test --format json > operations.json || status=$?
case "$status" in
  0|13|14) jq -r '.declaredSelection.status' operations.json ;;
  *) printf 'Operations inspection failed (exit %s)\n' "$status" >&2 ;;
esac
exit "$status"
```

The [archived Stock Records check](../../qualification/qualify-independent-operations.py)
`exercise_stock_inspection` verifies `satisfied`, `incomplete` and `partial`
with their process statuses, and checks for empty report stdout on abort.
Callers using `GitOpsRenderer.operations(request, out)` receive the completed
`ExitStatus` directly. Owned failures propagate as exceptions.

Inspection completes the selected Models and checks the declared evidence
available to the inspection collector. Some publications may be pending. Use
`ops validate` for strict intrinsic publication validation, or run `render`
to exercise actual joint preparation, checks and rendering. A satisfied
declared scope gives no deployment-readiness result.
