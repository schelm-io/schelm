# Order: Package-owned Scripts through the executable CLI

Order renders its existing full output: one runtime ConfigMap, three KafkaTopics
and one KafkaUser with direction-derived ACLs and the applicable password Secret
reference. There is one current Order renderer. It does not add a Deployment,
Service or Ingress or prove running credential consumption.

## Renderer and authoring boundaries

`ApplicationPackageRenderer.render(PackageMetadata, Environment, Application,
PackageRenderContext)` returns `RenderOutput`: contributions plus deferred bundle/check
policy. `RenderRuntime.render(...)` applies postprocessing, finalizes and checks, then
returns `ArtifactSnapshot`. See [postprocessing and ownership](../../modules/runtime/POSTPROCESSING.md). The JDK-only artifact/provenance value contracts live in the API;
planning/execution implementations remain in runtime. The built-in and Keycloak
class renderer use the same current output contract. See the [PoC policy](../../AGENTS.md).

`order-schema` contains the concrete `OrderApplication` root and its generated
input schema. The reference Operator supplies the stage Environment.
`order-config-projection` contains the application assembler and compiled
OrderConfigEntriesProjection. Order has no Package renderer or Journey class.
Its `applicationYaml` method renders the same document for local application
tests and `ConfigMap.data['application.yaml']`; only the Kubernetes wrapper
belongs to the deployment render. The [application testing example](../../integration/reference-render/src/test/groovy/io/schelm/demo/ApplicationYamlRenderingSpec.groovy)
compares both paths through finished Packages.
`order-package` preserves the original Schema/projection/Supplier/target JARs and
assembles authoritative text in the outer archive:

```text
package.yaml
render/provide-kafka-topics.render.groovy
render/prepare-kafka-user.render.groovy
render/10-order.render.groovy
render/2-kafka.render.groovy
render/3-kafka-user.render.groovy
render/OrderViews.groovy
render/SupplierRender.groovy
```

The outer descriptor selects `renderer: {script: {}}`, exact target types with
target-owned scope annotations and those explicit entry/helper paths. The
Supplier resolves names, prepares admitted Topic views, and prepares KafkaUser.
Order's entry uses those resolved names for its ConfigMap. Separate Supplier
entries then emit Topic and User. Worker selects the same Kafka preparation and
resource entries. Keycloak remains a class renderer. See
[the Script contract](../../docs/contracts/script-package-renderer.md).

The Operations project selects one complete Environment document per stage.
The runtime passes the selected stage key to its generated factory and completes
the deployment's Application Model separately. The host builds invocation-local
`FactBindings` from the exact Environment and the deployment's assignments, then
checks the claims before accepting prepared values. Scripts bind the original completed
objects as `model` and `environment` alongside the selected `metadata`.

## Explicit local inputs and class identity

The [descriptor](../../modules/cli/fixtures/order/schelm.yaml) selects local
Application and Operator complete ZIP products with declared Package IDs/versions,
reviewed content pins and concrete Model sources. The App bundles concrete targets.
See the [producer/consumer contract](../../docs/contracts/package-distribution.md). Order additionally needs:

```yaml
render:
  defaultNamespace: order-workloads
  # Optional replacement bytes for the same declared Script/helper paths:
  # inputs: render-inputs
```

These are rendering inputs, not a renderer opt-in. Paths are relative to
`schelm.yaml` or absolute. Order requires its targets in the selected App product;
its required identity check rejects an unavailable namespace context. Namespace
is the effective check context for resources omitting `metadata.namespace`, not
an inference from `Environment.name` or a field inserted into output. Operations
must supply the actual intended deployment context. The reference uses one
example check context for both stages, not a recommendation to co-deploy them.
Configuration still uses the existing Klum descriptor schema, YAML parser,
duplicate detection, generated JSON Schema and validation path.

The Package declaration always selects exact entry/helper paths. Default bytes
come from the verified, materialized outer `render/` directory. `render.inputs` replaces those bytes from
a local directory without rebuilding Package or targets; unlisted files are
ignored. Declare transitive source helpers too. Entries end in `.render.groovy`;
helpers use other `.groovy` names. Declaration order defines execution order;
`RenderPlanner.plan` receives explicit `SourceSelection` entries. It never discovers
unlisted Scripts and there is no renderer-JAR text fallback.

`PackageScriptInputs` validates declared paths and escaping local symlinks and
selects the actual directory in place. Preparation snapshots and compiles those
exact bytes. Package-source origins identify `package:<archive-URI>#<digest>`,
the materialized source URI and relative path. Explicit local replacements use a
`checkout-override:<directory-URI>` root and their actual source URI. No temporary
copy or invented line mapping obscures provenance. Adapter errors additionally
name the Package source, built-in selection and local override directory.

The host selects its fixed built-in implementation. All actual Schema roots,
definition/override roots and target types retain their exact defining-JAR checks
before Model evaluation. Registration uses each exact target's public unkeyed
Create factory. Registration and Script compilation share the selected product
loader and preserve Model/target/RenderScript class identity. The loader is closed and TCCL restored after success
and failure. The adapter caches no plan/compiler across calls; class unloading,
GC, multi-version isolation and arbitrary Groovy side-effect rollback are not
promised.

## Artifact and check policy

`PackageScripts` returns a complete successful ContributionLedger and owns no
Kubernetes scope or bundle policy. The built-in renderer explicitly assigns every
contribution, in encounter order, to `application.yaml` using `YamlBundle`, rejecting
empty output. It uses the selected targets' qualified scope annotations for core ConfigMap and
Strimzi KafkaTopic/KafkaUser plus Operations' default namespace to the independently
callable `KubernetesDuplicateCheck`. Destination, VIOLATION and UNCHECKABLE findings
block the returned snapshot. No artifact is discarded.

The CLI's `YamlStdout` accepts exactly one `application/yaml` artifact and rejects
zero, multiple or other-media results before printing. It buffers until rendering
and checks succeed. stdout contains only completed YAML; Model/Script diagnostics
use stderr. Input, prepare, Script, backend, postprocessing and required-check failures
produce no partial successful YAML; use the exit-status catalog below for numeric outcomes.

With `--output ./rendered`, the CLI publishes the same finished snapshot through
`ArtifactPublisher`, without rerendering or reformatting. Order's declared path
is `rendered/application.yaml`. Directory mode has empty stdout and replaces the complete generated directory,
including manually edited/extra prior files. A complete snapshot is staged before
old-directory backup and new-directory promotion. Rendering/check/staging failures
leave the previous destination unchanged; the [exit-status catalog](../../docs/reference/exit-status.md)
distinguishes their numeric outcomes. Rename failures are fatal (20); backup cleanup
after commit is fatal (21). Diagnostics identify phase/state without claiming rollback.
After successful promotion, cleanup failure explicitly reports that the new
destination is complete and backup remains. Both renames require atomic directory
moves on one local filesystem: output is completely old/new or briefly absent,
never partly written. There is no copy-in-place fallback or durability promise.
Command start clears old staging; retained backup requires manual inspection.
The generic publisher also accepts multiple artifacts and empty snapshots (an
existing empty destination), tested with a small non-Order fixture. See the
[staging and fatal-publication contract](../../modules/runtime/PUBLICATION.md).

The existing [bundle, scalar and Kubernetes List limits](https://github.com/schelm-io/schelm-manifests/blob/main/README.md#yaml-bundles-and-final-content-duplicate-checks)
remain: identity checking does not expand Lists, guess context or replace schema
validation. The engine’s `:schelm-cli:checkPublishedPackages` task validates
actual CLI output against the pinned Kubernetes v1.35.0 and Strimzi 1.3.0
original definitions.

## Build and reproduce with complete products

Prepare Java 21, the Python validator and verified Keycloak contracts as described
in the [validation guide](../../docs/agents/validation.md), then from the repository root:

```sh
bash qualification/qualify.sh /absolute/new-results /absolute/keycloak-upstream /absolute/schelm-manifests
cp -R modules/cli/build/gitops/order /absolute/gitops-order
cp modules/cli/build/libs/schelm-cli.jar /absolute/schelm-cli.jar
cd /absolute/gitops-order
java -jar /absolute/schelm-cli.jar resolve . -e test
java -jar /absolute/schelm-cli.jar render . --environment test > test.yaml
java -jar /absolute/schelm-cli.jar render . --environment prod > prod.yaml
java -jar /absolute/schelm-cli.jar render . --environment test --output ./rendered-test
java -jar /absolute/schelm-cli.jar render . --environment prod --output ./rendered-prod
cmp test.yaml rendered-test/application.yaml
cmp prod.yaml rendered-prod/application.yaml
```

The authoritative runner publishes independent thin JARs and completed ZIPs to one clean isolated
Schelm Maven repository, including support/library/backend before dependent builds.
Normal builds compile maintained targets and never run the optional generator.
The executable uses no loose project classes, source substitutions or test host.

Focused fixtures preserve every parsed test/prod resource/value from the earlier
qualified parity evidence. They are not a second renderer or a historical Package
gate. Tests retain local replacement edits, Model identity/value stability,
missing inputs, renderer/target artifact and class mismatches, intended failure
phases, namespace/scope failures, authoritative text/no fallback, repeated calls and loader/TCCL
restoration. Full current qualification retains Worker, Keycloak, authoring
metadata and generic design probes. Report hosted CI separately for the exact head.
The same completed artifact bytes are qualified through stdout and complete
directory output. No cluster, credentials or apply is involved.
