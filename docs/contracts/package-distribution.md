# Transparent complete Packages: producer to GitOps consumer

## Ownership and producer assembly

| Product artifact | Bundled | External requirements |
| --- | --- | --- |
| `order-package` | Order Schema, preparer, Supplier, original Scripts and targets | Engine runtime |
| `worker-package` | Worker Schema, preparer, Supplier, original Scripts and targets | Engine runtime |
| `ops-package` | Reference Ops Schema and its private closure | Engine runtime |
| `keycloak-package` | Keycloak Schema, preparer and class renderer | Engine runtime and exact Keycloak deployment contract |
| `keycloak-operations-package` | Environment Schema and original Keycloak deployment contract | Engine runtime |

The CLI supplies the shared Engine API, Groovy 5.1.3, KlumAST 4.3.0-rc.2,
validation, Kubernetes helpers and target support. Application and Operations
Packages share one selected loader. Each Operations Package owns its concrete Environment.
See [independent delivery and layout](independent-operations.md).

The [producer convention](../../tooling/gradle-plugin/README.md) uses
standard Gradle Zip tasks with deliberate bundled/provided configurations.
Ordinary POM/private dependencies require no Schelm metadata. Gradle resolves
transitives; assembly subtracts provided modules and rejects version disagreement.
Order adds its compile-only concrete targets explicitly. Standalone Ops includes
its own thin JAR plus its ordinary implementation/runtime dependency closure.
Nontransitive role-owner configurations select the exact Schema/renderer/target
JARs, independently of classpath order or filename guesses.

```text
package.yaml
lib/order-schema-0.1.0-SNAPSHOT.jar
lib/order-config-projection-0.1.0-SNAPSHOT.jar
lib/schelm-manifests-base-<manifests-version>.jar
lib/schelm-manifests-kubernetes-<manifests-version>.jar
lib/schelm-manifests-strimzi-<manifests-version>.jar
render/10-order.render.groovy
render/OrderViews.groovy
```

Every selected library is embedded byte-for-byte. Duplicate member names and
classes fail; no relocation, metadata merge, nested loader or arbitrary duplicate
exclusion is used. Service files and Groovy extension descriptors remain inside
their original JARs and use ordinary multi-JAR discovery. Producer tests execute
both service providers and private extensions from separate finished JARs.

Order's owned renderer JAR production omits the complete technical render-resource
prefix. Its executable text has one owner under outer `render/`; there is no hidden
classpath copy or fallback. Foreign private JARs are never rewritten. Existing
JSON Schemas, target provenance/original definitions/licenses and other resources
remain in their original JARs. Order/Worker/Ops package their existing schemas;
Keycloak Schema/fixture currently package none. GDSL remains a separate classified
authoring artifact. No new editor acceptance is claimed.

Use affected Wrappers with Java 21 and the same isolated Schelm Maven repository
as prerequisite producers. After those are published, for example:

```sh
./examples/order/gradlew -p examples/order \
  -Dmaven.repo.local=/path/to/isolated-maven check publishToMavenLocal
```

`packageZip` builds the product under `build/distributions`; `repeatPackageZip`
and `verifyPackageAssembly` compare fixed-input archive bytes, original member
bytes, role/resource ownership, provided exclusions and contract requirements.
Publishing the complete product depends on verification. Thin compile/authoring
artifacts remain useful. The product publication has extension `zip` and no private
dependency POM contract for consumers. The convention retains the selected Gradle
configurations and standard dependency-report evidence for the SBOM follow-up.
Repeat assembly does not establish reproducible upstream compilation.

Before original-input comparisons, every `verifyPackageAssembly` task calls the
public runtime entry point `ProductArchive.validate(Path)`, using the published
runtime and its normal provided dependency classpath as a build tool. That entry
point uses the same production preparation implementation for layout, portable
paths, type attributes, expansion, inner JARs and exact roles; the producer does
not maintain another archive policy. Temporary materialization is always removed.
Each call receives a fresh single-product budget with the existing invocation
ceiling. Consumer resolution still shares one budget across the selected pair and
checks cross-product classes and the exact shared contract requirements and offers. Producer
qualification needs no selected counterpart, locator, lock, checkout or Model.

The Gradle-level negative control builds an otherwise valid product with a large
ordinary private-JAR manifest: `packageZip` succeeds, while the actual
`verifyPackageAssembly` task fails in runtime preflight. Original JAR/text byte
comparisons, provided exclusions and repeated assembly remain separate producer
checks after that preflight.

A producer may set `schelmPackage.licenseFile` to include a license at the
exact root path `LICENSE`. ScHelm's example Packages use this for their own
material, including original render text. Bundled libraries retain their own
legal resources inside their unchanged JARs. The optional license member is
covered by the whole-archive digest and follows the same ZIP validation as
every other member.

## Authoritative outer descriptor

All current producer-built products also carry a standard CycloneDX BOM at
`metadata/sbom.cdx.json`. It describes selected JARs, executable text and external
requirements; it is separate from this operational descriptor and whole-product
pins. [SBOM producer contract](package-sbom.md)

`package.yaml` uses the fixed ScHelm-owned
[`PackageSchema`](../../modules/runtime/src/descriptorSchema/groovy/io/schelm/distribution/schema/PackageSchema.groovy).
The producer declares Model roots with exact defining JARs, authoritative outer
Scripts and optional compiled targets. Order and Worker select the built-in
Script/YAML renderer; Keycloak selects a concrete class renderer. The choices
are mutually exclusive:

```yaml
# Each Application declares trivial mode or a joint preparer with its exact bundled JAR.
preparation: {mode: trivial}
# preparation: {mode: joint, type: example.DeploymentPreparer, jar: lib/example-preparer.jar}
renderer:
  script: {bundle: application.yaml}
# Alternatively, for a class renderer:
# renderer: {type: example.KeycloakRenderer, jar: lib/keycloak-renderer.jar}
```

Script mode requires nonempty targets and entries. Scope is mandatory on each
selected class's `@TargetResource` annotation, owned by its defining target
library and qualified against original definitions. The Application selects
types without a separate scope mapping; GVK does not determine scope.
There is no renderer JAR role in Script mode. Defining-artifact obligations remain
for every actual Model, preparer and target class. Joint preparation may also
declare an ordered `views` list. Each occurrence declares a view `type` and its
exact defining `jar`, with an optional role `mount` and an optional directly
owned Model `sourceMember`. Omitted mounts denote the root role scope.
The complete emitted
Order/Worker descriptors are generated from their Package projects' build.gradle.
See [the Script renderer contract](script-package-renderer.md) for the bounded
bundle, target-registration and Supplier-text selection rules, and [independent Operations inputs](independent-operations.md).

Each Model root may declare `schemas`, a list of exact flat filenames below
`META-INF/schelm/json-schema/` in that root's defining `jar`. The list is producer
metadata for data-only authoring export. The Application declares the full root
schema. The Operations Package declares the full Environment and keyed builder-body
resources. The body describes the complete document for a stage whose key
comes from the invocation. Other resources are selected by exact declaration.
A missing resource fails export. Rendering uses the completed DSL factories.

Applications may also declare named `inputs` for checkout data. Each declaration
fixes `type`, exact `jar`, root `schemas` and a mandatory Boolean `required` flag.
It binds the same-named direct typed LINK before Application authoring; the
Application Schema owns consumption. Input resources use the same flat filenames
and exact-owner extraction. Operations Packages cannot declare inputs. See the
[typed checkout contract](typed-checkout-inputs.md). These files are Git-owned
deployment data, not extra archive roles or new lock entries.

Explicit resource ownership in a **finished Package** is the consumption contract;
producer authors need not enumerate
all generated filenames.
The [Gradle plugin](../../tooling/gradle-plugin/README.md) derives these declarations
from existing root/body-root configuration and generated authoring-resource
information where feasible, while retaining exact names and defining-JAR ownership
in `package.yaml` and qualifying the finished result. Consumer-side discovery
remains unchanged.

The exporter's reference check is limited to the generated KlumAST 4.3.0-rc.2 subset.
The version-matched `klum-ast-json-schema-tool`, invoked by the published plugin,
emits a root `$ref` and `$defs`,
object/property and map-value schemas, array `items`, and constraint `allOf`/`anyOf` entries.
Its references are same-document JSON Pointers to one `$defs` entry, with URI
percent encoding and JSON Pointer escaping. The packaged exports and their references are exercised by the CLI suite's
independent reference census, including the concrete Supplier inputs.

Inspection starts at the document root and descends only through values of `$defs`
and `properties`, object-valued `additionalProperties` and `items`, and elements of
`allOf`/`anyOf`. Definition/property **names** are data, including a name such as `$ref`.
Annotation and literal payloads (`default`, `examples`, `const`, `enum`, extension
metadata) are opaque, even when they contain objects with `$ref` or schema-like keys.
Each inspected `$ref` must name an existing object-valued definition in the same
resource. References are checked without following them, so recursive definitions
need no reference traversal or class loading. Original resource bytes are unchanged.

External-file/remote references, anchors, `$id` rebasing and dynamic/recursive
reference keywords are outside this subset; reference/scope keywords at inspected
schema locations fail export. Other keywords/applicators are not inspected. This
is a bounded integrity check, not JSON Schema metaschema or instance validation,
and it does not establish reference correctness for other dialects/applicators.
A producer needing broader semantics must use existing JSON Schema tooling and
qualify that boundary separately; this helper is not a general resolver.

Operations Packages declare `roots.environment`. Applications declare `roots.application`
and a renderer. Every role's `jar` names an exact member of `jars`.
The optional `requiresContracts` maps each Application contract ID to one
main-JAR coordinate, its SHA-256 digest and the consumer's class anchors.
`providesContracts` maps each Operations contract ID to the coordinate, exact
bundled member and its offered class anchors. The selected original JAR must
provide the declared types and match the consumer's coordinate and digest before
a lock can be created. Byte-identical duplicate classes fail admission.

`scripts` requires `directory: render` and nonempty `entries`; `helpers` may be
empty/absent. Entry paths end in `.render.groovy`, helpers in other `.groovy`
names. Lists retain their declared order; paths and parent spelling must be unique
without case aliases, and Script/helper selections must be disjoint. IDs/versions
must be nonempty without surrounding whitespace. Class-name declarations must be
fully qualified JVM names, always data rather than descriptor-selected types.

The bounded UTF-8 parser retains the 64 KiB descriptor byte ceiling and allows
at most 12 nested mapping/sequence containers. It rejects anchors (including unused
ones), scalar/collection aliases, merge keys, multiple documents, duplicate keys, unsupported
tags, unknown fields, invalid shapes and wrong scalar/list-item types. SnakeYAML's
safe constructor and Klum's ordinary `PackageSchema.Create.FromStruct` are used.
Scalar data is String or literal `true`/`false` Boolean where the fixed Schema
admits it; mapping keys remain Strings. Booleans are needed for input requiredness,
not a general scalar-coercion mode.
No Package classes, Models, renderer implementations or Scripts are loaded during
metadata construction. There is no Groovy descriptor input, polymorphic type
selection, Package-source compilation or legacy outer Properties mode.

Producer declarations use the same nested maps/lists and pass data through the
small Java-callable `ProductDescriptor.fromStruct(Map, String)` contract.
`PackageDescriptorWriter` bridges build tools in a Java-21 process: bounded data
input, trusted FromStruct construction, ordinary KlumAST/Jackson structured
output and deterministic YAML. Gradle supplies JSON as data so the build does
not need to load Groovy 5 in Gradle's embedded Groovy. KlumYaml emits with the
descriptor's 64 KiB UTF-8 limit and depth-12 limit. It preserves mapping and
sequence order, quotes ambiguous String keys, emits lowercase Boolean literals
and writes LF line endings. Repeated fixed inputs produce identical bytes. Before writing,
the Writer reparses the emitted bytes through the same trusted contract and
compares the complete typed projections with exact value/list-order equality.
Parseable YAML alone is insufficient: any unsupported or value-changing emission
fails before creating/replacing the descriptor. Scalar controls include NEL
(U+0085), CR/LF/tab, Unicode line/paragraph separators, quotes/backslashes,
NUL/control characters, BOM, supplementary Unicode and combining sequences.
The common finished-product preflight still validates the assembled ZIP.

### Existing KlumAST/Jackson structured output

The completed trusted Schema uses the existing published `klum-ast-jackson:4.3.0-rc.2`
module's [ordinary POJO output](https://github.com/klum-dsl/klum-ast/blob/753fa2d0b9f3638b0d21b20c2d1d0fad0dee104e/docs/user/Jackson-Integration.md#export)
through `JsonMapper.convertValue`. A real Order
probe confirmed exact field selection, nested objects and sequence order without
Owner/Builder/synthetic state. Standard `NON_NULL` inclusion omits absent roles;
root/type `@JsonPropertyOrder` and alphabetical fallback make member order stable.
`@JsonProperty` on the two enum constants selects the same external tokens as
`@Struct.Name` for FromStruct/JSON Schema. Struct naming does not configure Jackson
implicitly. The Jackson adapter uses the Jackson 2.23 family.

The mapper receives only ScHelm's fixed completed descriptor Schema. The
optional KlumAST YAML module emits its projected data tree. The existing
SnakeYAML reader still calls ordinary FromStruct and owns descriptor admission
and the post-emission semantic check.

### JSON Schema and authoritative runtime constraints

The same compiled Klum definition generates
`META-INF/schelm/json-schema/io.schelm.distribution.schema.PackageSchema.schema.json`
in the runtime JAR (also in the packaged CLI). It documents fields and projects
object/list/scalar shapes, required input members, closed property sets, exact
kind enum tokens and supported literal string patterns. The full qualification
validates all five actually emitted descriptors against these exact packaged bytes, with malformed
shape/requiredness/unknown-field negative controls.

Ordinary Schema `@Validate` methods remain authoritative for kind-dependent
required/forbidden roles, owner-to-membership relationships, unique target types,
path and parent-case aliases, Script/helper suffixes and disjointness. These
cross-field/element constraints are not projected into JSON Schema. The current
KlumAST projector describes the Java whitespace-sensitive ID/version, class-name
and JAR-path regular expressions rather than translating their character classes
and groups. Their exact spelling/blankness constraints therefore remain runtime
checks too. Collection `@Size` constraints are described but do not produce
`minItems` in this projection; nonempty JAR/target/entry lists remain runtime
constraints. JSON Schema acceptance therefore does not establish runtime validity: qualification explicitly shows that
an Application without a renderer, or a descriptor with an empty JAR list, passes
the projection but fails FromStruct.
Physical membership, hashes/CRC, bounded extraction, class collisions and concrete
class/CodeSource owners belong to `ProductArchive` and execution preflight,
not Schema annotations. No editor-export command is introduced.

Missing, unknown, duplicate or inconsistent fields fail data preflight. Each root,
renderer and target class must occur in its declared defining JAR. Thin descriptors
remain incidental compile resources and cannot override any outer field. Only
explicit member JARs become ordinary file URLs in one parent-first loader, in App
then Operations descriptor order. The extraction directory itself is never a load URL.
The Script renderer’s `targets` sequence groups fully qualified target types by original
`lib/` member. Each owner and each type occurs once across the sequence.

```yaml
targets:
  - jar: lib/example-supplier-5.1.0.jar
    types:
      - example.supplier.SupplierDeployment
```

The Gradle Producer generates these groups from explicit artifact selection.
The outer descriptor supplies the complete declared selection for Runtime
admission. Custom Producers can supply the groups directly.

Actual root/renderer/target class CodeSource and types are checked before renderer
construction or Model evaluation; Order keeps its additional exact identity checks.

## GitOps retrieval and pins

A fresh checkout needs its repository, deployment and Operations documents
alongside its Models. With the root convention, the repository policy only
needs to identify the stage and whether it is production.

```yaml
# schelm-repo.yaml
stages:
  test: {production: false}
```

```yaml
# ops.schelm.yaml
repository: https://example.invalid/maven/
profiles:
  default:
    package:
      id: reference-ops
      version: 0.1.0-SNAPSHOT
      location: maven:io.schelm:ops-package:0.1.0-SNAPSHOT
stages:
  test: {environment: models/test.groovy}
```

```yaml
# schelm.yaml
deploymentId: order-east
repository: https://example.invalid/maven/
applicationPackage:
  id: order-service
  version: 0.1.0-SNAPSHOT
  location: maven:io.schelm:order-package:0.1.0-SNAPSHOT
models:
  application: models/application.acme-order-application.yaml
render:
  defaultNamespace: order-workloads
```

Locations also support checkout-relative local paths, absolute file URLs and direct
HTTP(S) URLs. Only Maven locators need `repository`; they select literal
`group/artifact/version/artifact-version.zip`. No POM/BOM resolution, version ranges,
classifiers, timestamped snapshots, redirects or URI-userinfo/query/fragment
handling is supplied. Resolve can use [one explicit HTTPS Basic repository
binding](repository-authentication.md) with named env/file references outside the
descriptor; it does not change pins or Package trust. A literal SNAPSHOT name works with reviewed immutable content pins.

## Stage-aware archive admission

```sh
schelm resolve /path/to/gitops -s test
schelm render /path/to/gitops -s test -o /path/to/rendered
```

Production requires a reviewed lock for each Package used by the command.
Other stages default to optional; a repository can require locks there too.
Any present applicable lock is binding. A pair may use a lock for one Package
and an exact local selection receipt for the other. Intrinsic Operations
consumes the Operations Package.

Ordinary `resolve` verifies any applicable locks and updates generated local
receipts after the selected artifacts pass admission together. A local receipt
identifies the exact role, Package ID and version, archive format, runtime and
normalized locator. The bounded `.schelm/resolutions.properties` index stores
only hashes of selection keys and the matching archive digests. It supplies
local replay evidence. Reviewed locks make the chosen digest available on
other machines.

```sh
schelm resolve --checkout /path/to/gitops --operations default -s prod --write-lock
schelm resolve /path/to/gitops -s prod --write-lock
```

The default lock paths are `locks/<stage>/operations/<context>.lock` for the
shared Operations Package and `locks/<stage>/deployments/<deployment>.lock` for the
Application. Operations, Application and Release Group pins each record
`lockFormat=1`, `format=1` and `runtime=1`, plus `scope`, `target` and `stage`.
An Operations pin sets `scope=operations` and records `operations.id`,
`operations.version`, `operations.sha256` and `operations.profile`. An
Application pin records the corresponding `application.id`,
`application.version` and `application.sha256`. Archive digests cover the
complete ZIP. `--write-lock` updates one owned pin after role or pair admission.
Application writes enforce the selected Operations Package's stage policy.
For an unchanged intrinsic role, ID and version, a write retains the reviewed
digest even if the locator changes. Publish and select a new version for
different bytes. Review changed pins alongside the authored selections.

Explicit `resolve` checks selected local paths and file URLs, including Maven
locators backed by a file repository, even when the expected archive is cached.
Different bytes at the same selection produce expected and actual digests.
Warm HTTP(S) resolve can reuse a verified archive. A cold retrieval must match
any existing digest expectation. Locations alone supply no publisher
authentication.

Render, schemas and intrinsic Operations use verified local archives and can
prepare them again if the generated trees were removed. Replay performs no
Package source retrieval, credential reads or lock writes. Missing evidence or
an unavailable expected ZIP fails before Model completion. Trusted authored
Groovy executes with its ordinary host access.

## Verified bounded preparation

The downloaded cache is `.schelm/packages/<sha256>/product.zip`. The whole-product
hash is verified before any extraction. A new `.schelm/prepared/<sha256>` tree is
built in a fresh staging sibling and atomically promoted only after complete
validation. A failed attempt never returns a partial prepared product. Use one
exclusive writer and a local filesystem supporting the individual atomic moves.
Follow [cache recovery](#recover-the-local-package-cache) to remove damaged
generated files and restore the expected Package.

Every reuse rehashes the outer ZIP and compares each prepared file with bytes from
that pinned archive. Missing/extra files, modified JARs/text/descriptor, links and
unexpected directories fail. A local cached hash manifest is not a trust source.

### Recover the local Package cache

Pause other ScHelm invocations for the checkout before moving cache files.
`resolve` serializes writes with an exclusive lock on
`.schelm/resolution-writer`. Keep that file in place. If another resolver owns
the writer lock, wait for it to finish and retry. Preserve the Git-owned
repository policy, descriptors, Models, assignments and reviewed pins.

- **Missing or damaged prepared tree.** Keep the verified
  `.schelm/packages/<digest>/product.zip`. If preparation reports a modified
  or incomplete tree, move `.schelm/prepared/<digest>/` out of the checkout.
  Rerun the same render, schema export or Operations command. It rebuilds
  the tree from the verified ZIP. An already missing tree can be rebuilt
  directly.
- **Missing or damaged ZIP.** Keep the pin and the local selection index so
  they retain the expected digest. Move a damaged
  `.schelm/packages/<digest>/product.zip` out of the checkout so resolve can
  restore it. With an already missing ZIP, start at resolve. Run ordinary
  `schelm resolve --deployment orders -s test` (or
  `schelm resolve --operations platform -s test` for Operations Package recovery)
  against the trusted Package source. With valid existing evidence, newer or
  changed bytes for that same selection fail the digest check. Confirm the
  admitted SHA-256 on stderr and rerun the original command. If the expected
  archive is unavailable, obtain those exact bytes from the producer or a
  trusted artifact store. A prepared tree cannot supply the finished ZIP.
- **Full or malformed index.** `.schelm/resolutions.properties` is generated
  checkout-local evidence, bounded to 4,096 entries. A new selection cannot
  be recorded when the index is full. A corrupt index can block any
  selection that needs to read it. Retain the expected archive digests
  from prior resolve receipts or the producer before moving the index.
  From the checkout root, move the file to a temporary directory outside
  the checkout.

  ```sh
  cache_backup=$(mktemp -d)
  mv .schelm/resolutions.properties "$cache_backup/"
  schelm resolve --deployment orders -s test
  ```

  This rebuilds local selection evidence for the selected scope as needed.
  Existing reviewed pins still enforce their digest. An unlocked selection
  loses its prior digest expectation when its index entry disappears, even
  if the old ZIP is still cached. Compare the newly admitted digest against
  the retained receipt before using that selection. If it differs, stop
  and restore the trusted source for the expected bytes. Move the newly
  rebuilt index aside too, since it recorded the unexpected digest.
  Resolve again and confirm the digest before replay. A deliberate upgrade
  instead needs a new, reviewed version selection. Resolve the other
  needed scopes individually.

Retrieval limits each product to 64 MiB while copying local files or receiving HTTP
body bytes, including chunked responses without Content-Length. An excessive
advertised length fails before body materialization; the actual streamed bound
also applies when a hint is missing or false. Failed transfers leave no partial
promoted archive or download temporary file.

Each HTTP retrieval has a fixed 60-second deadline covering the complete response
body and retains the 15-second connection timeout. The deadline waits for the
asynchronous file subscriber to finish; it does not rely on the JDK request
header timeout. Expiration or interruption cancels the request and active body
subscription, closes the transfer file before cleanup and shuts down that
one-request client without waiting on a stalled body. An interrupted caller keeps
its interruption status. Tests inject a short package-private deadline; the
production CLI exposes no new timeout configuration. Reviewed locks, existing
prepared products and complete previous output survive a failed transfer.

[Apache Commons Compress 1.28.0](package-archive-validation.md) supplies outer ZIP
metadata and decompression. A small footer allocation guard and the JDK's actual
entry count bound eager reader construction; ScHelm no longer decodes central or
local headers itself. Outer size and each expanded member are limited to 64 MiB,
total outer expansion to 128 MiB, outer entries to 4096 and descriptor bytes to
64 KiB. Paths use at most 1024 ASCII characters and 32 portable segments; escaping, repeated, case-aliased,
backslash, reserved device-name, file/directory-aliased and nonregular entries
fail. Raw type attributes are checked regardless of claimed creator platform.
ZIP64, multidisk/encryption, path-altering Unicode extras and unsupported
compression methods fail. Stored/deflated entries and inert metadata use the
library reader. Actual sizes/CRCs and declared membership remain mandatory;
ScHelm does not validate the entire ZIP specification or require irrelevant
local metadata to duplicate the authoritative central view.

Inner JAR constructor preflight bounds allocation before opening each JAR.
Per-JAR limits remain 16384 entries, 64 MiB per expanded resource, 128 MiB expanded
data and 64 KiB per manifest. One invocation shares a 32768-entry and 256 MiB
expanded-data allowance across both products, checked against declared sizes
and actual bytes. Each resource is read and its size/CRC verified without
activating JAR signature verification. Implicit Class-Path/index, multi-release
classes, signed/sealed JARs, hidden technical render resources and duplicate
classes within/between products or against runtime remain errors, including
identical classes. Preserved bytes do not imply new signature/sealing or
incompatible-private-library isolation support.

The same outer pass writes staging or directly compares prepared bytes, retaining
member hashes in memory. The inner verification pass records class ownership for
role, cross-product and runtime collision checks, avoiding separate JAR rehashes
and class scans. Every invocation still hashes the whole archive, verifies outer
members and fully validates inner resources. No validation result, cache manifest
or work allowance persists between invocations.

## Text, provenance, inspection and execution

Prepared Order text is the default source. `render.inputs` selects an explicit
checkout replacement directory for the same declared relative paths. Both routes
validate selected paths, reject escaping symlinks and prepare exactly declared
entries/helpers. No incidental directory discovery or JAR-resource fallback runs.
The planner captures the actual files; provenance distinguishes pinned Package
source URI/digest from explicit checkout overrides and retains relative paths,
source/contribution identities and captured bytes. It does not substitute a
copied temporary file for the original source identity.

Use ordinary ZIP/JAR tools, hashes and `diff` to inspect descriptors, original
component bytes and outer render text without classloading, compilation or code
execution. Inspect Worker or Keycloak renderer behavior through the producer
source and qualified execution.

Execution preserves RenderOutput → Operations/Schelm postprocessing → artifact
formation/bundling → final ArtifactChecks → publication. Integrity, preparation,
Model, processing and check failures stop before publication. `schelm.io/` is the
fixed technical annotation identity; `deploymentId` remains independent of Package
version and checkout. The [directory publisher contract](../../modules/runtime/PUBLICATION.md)
retains staging, retained-backup refusal, individual atomic renames under documented
filesystem assumptions, no automatic rollback, and fatal status 20 once replacement
begins, or 21 for backup-cleanup errors with a complete promoted destination; see
the [exit-status catalog](../reference/exit-status.md).

Before opening that publisher or starting Package/Model work, the CLI protects its
whole publication footprint: destination plus `.<name>.schelm-staging` and
`.<name>.schelm-backup` siblings. All names come from the generic publisher's
pure `ArtifactPublisher.publicationPaths(Path)` plan, also used by its constructor.
Normalized paths, existing filesystem aliases and reserved absent case aliases
cannot replace the checkout, an ancestor containing it, or resolver-owned
`.schelm` inputs. A checkout at either derived sibling is rejected before stale
staging cleanup or retained-backup handling; normal checkout child output remains
supported. The publisher itself has no GitOps-specific path policy.

Two product pins cover the external Package closure. Reproducing a render also
requires fixed runtime executable/build bytes, Java/execution environment, checkout
Models/configuration, selected Environment, replacement Scripts and other explicit
processing/check inputs. A runtime contract number does not pin runtime bytes.
