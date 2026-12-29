# Schelm CLI

The CLI resolves and verifies Packages, renders from pinned local archives and
exports packaged editor schemas. A Klum Schema supplies the Picocli CommandSpec.
One FromStruct call constructs the command tree before the CLI verifies the selected request and binds its handler.

## Authoring commands

The private [CLI Schema](../cli-schema/src/main/groovy/io/schelm/cli/invocation/InvocationSchema.groovy)
declares each command on the root. The field `@CliCommand RenderInvocation render`
registers the `render` verb and holds the completed request. Existing
`CheckoutOperation.checkout` declares positional index zero for `render`.
The concrete command declares its remaining inputs.

```groovy
/** Render the named Environment from verified local Packages to stdout or a complete output directory. */
@DSL
@CliPolicy(shortAliases = CliSetting.ENABLED)
class RenderInvocation extends CheckoutOperation {
    /** Explicit Environment name; no ambient deployment selection. */
    @Struct.Required
    @Validate({ it != null && !it.isBlank() })
    String environment

    /** Complete output directory; omission selects one YAML artifact on stdout. */
    @Validate({ it == null || !it.isBlank() })
    String output
}
```

The root enables ordinary option discovery and leaves short aliases disabled.
Each command inherits the effective settings and can override them
independently. For an eligible scalar property, the generated long name keeps
the authored spelling (`--environment`). Automatic short aliases use the
first character (`-e`, `-o`). Explicit names and positionals replace generated
syntax. For example, `promote` declares `--to-version` for `targetVersion`.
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
working directory and pass the path to a checkout that contains `schelm.yaml`.
Gradle Shadow merges the runtime service registrations and Groovy extension
metadata into the executable. [Shadow resource merging](https://github.com/GradleUp/shadow/tree/9.6.1/docs/configuration/merging)

The executable carries the ScHelm license at `META-INF/LICENSE`. Find external
attribution under `META-INF/third-party/`, organized by group, module and
version. Legal files carried in the original JAR retain their paths under that
JAR's filename. Versioned supplemental files document their exact upstream
sources.

```sh
java -jar /path/to/schelm-cli.jar resolve /path/to/gitops/order
java -jar /path/to/schelm-cli.jar render /path/to/gitops/order --environment test
```

The checkout selects exactly one completed Application product and one Operator
product by `id`, `version` and `location`. Locations support local paths, file or
direct HTTP(S) URLs, and `maven:group:artifact:version` with an optional top-level
`repository`. Run `resolve`, review/commit `schelm.lock`, then render. Existing locks
are verified, never refreshed; resolve also hashes selected local paths/file URLs
even with a warm cache. Changed local bytes fail with expected/actual digests;
missing/unreadable local sources fail with replay advice. `render` requires a lock
and replays verified cached bytes without source-freshness checks, including offline.
`render` and `schemas` never retrieve local/HTTP source bytes or read credentials.
Missing locks, pins or required cached archives return PACKAGE (6), with guidance
to run `resolve` and review the lock first. Local preparation from verified archive
bytes is allowed; a previously extracted tree is not required and cannot replace
a missing archive. HTTP(S) resolve may use a verified cache and does not establish
remote freshness. This separates ScHelm-owned retrieval; trusted Groovy still has
host access.

To intentionally use rebuilt products, remove only `schelm.lock`, keep `.schelm`,
run `resolve`, then review and commit the new lock diff. Both products are fully
validated before lock creation. Preserve the old lock in version control; do not
edit digests to suppress integrity errors. The same pinned bytes can move
between locations without a new Package format or lock. Private dependencies,
Schemas, renderers and concrete targets are assembled by the producer into a
transparent ZIP with unchanged member JARs. The trusted Klum-backed root `package.yaml` names
every JAR and its exact role. Schelm verifies the whole archive digest before
bounded extraction and checks materialized JAR/text bytes on reuse; only declared
JARs become loader URLs.
See the [producer-to-consumer contract](../../docs/contracts/package-distribution.md)
and [Order](fixtures/order/schelm.yaml) / [Worker](fixtures/worker/schelm.yaml) examples.

The CLI loads `schelm.yaml` as the KlumAST `GitOpsDescriptor` model. Its field
documentation and required entries generate a JSON Schema packaged in the executable.
After building the CLI locally and preparing complete Package artifacts, an external
GitOps checkout needs only the ordinary executable:

```sh
java -jar /path/to/schelm-cli.jar resolve /path/to/gitops/order
# Review and commit schelm.lock.
java -jar /path/to/schelm-cli.jar schemas /path/to/gitops/order
```

Use `--deployment orders` to select `deployments/orders/schelm.yaml` and its
sibling lock and schemas directory. A single-deployment checkout selects the
root descriptor by default. Local paths in both the deployment and Operations
project use the checkout root. An embedded `operations` block uses the same
typed model as a standalone `ops.schelm.yaml`.

`schemas` reads the verified local archives and exports the original authoring
resources and `associations.yaml`. The latter maps authored paths to their
schemas, including the Environment builder-body schema and the assignment
payload. The root descriptor and standalone Operations project schemas are
included. Each successful export replaces the selected deployment's generated
`schemas/` directory in full. Failed export preserves the previous directory.

`render -e test` selects the named stage and loads one complete Environment
from the Operator Package. The stage supplies the root key. The Application
completes from its own Models and typed inputs. The deployment can supply a
separate Fact assignment file for each stage. The runtime prepares the pair and
checks the selected assignments before rendering.

The CLI writes one completed YAML artifact to stdout when neither `--output` nor
`render.output` is set. Both directory selections publish the completed artifact
set. The destination's parent must exist. Shared Operations inputs, reviewed locks
and neighboring deployment publication paths are protected before rendering.
See [independent Operations delivery](../../docs/contracts/independent-operations.md)
and the [exit-status catalog](../../docs/reference/exit-status.md).

For all named artifacts, select an output directory:

```sh
cd /path/to/gitops/order
java -jar /path/to/schelm-cli.jar render . --environment test --output ./rendered
```

`-e`/`--environment` is required; `-o`/`--output` is optional. Options and the
checkout positional can interleave after the verb. Scalar duplicates fail.
`--help`/`-h` and `--version`/`-V` work at root and child without constructing
Models or services. Bare root is usage status 2. Argument files are disabled;
`@path` is literal and `--` ends option parsing. Commands never prompt or read stdin.

`-v`/`--verbose` combines occurrences before/after the verb: once requests DEBUG,
twice or more TRACE (`-vv` works). `-q`/`--quiet` selects ERROR and conflicts with
any verbose flag. Without these flags only, `SCHELM_VERBOSITY` accepts exactly
lowercase `error`, `info`, `debug`, `trace`; empty, padded and other tokens fail
with status 2. An argv selection bypasses that fallback. Absent fallback leaves
the Schema default INFO. Quiet suppresses resolve success notices, never errors
or requested YAML. Add `--stacktrace` / `-st` before or after the command for
technical exception details. Ordinary failures retain the original JVM messages,
frames and causal/suppressed graph; credential-owned failures use bounded
structural details without remote/JDK messages or ancestor cause copies. DEBUG/TRACE enable these automatically; INFO/ERROR do not. Quiet and stacktrace are independent, so
`schelm -q render checkout -e test -st` still shows technical failure detail.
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

Relative output paths resolve
against the process working directory; the output parent must already exist.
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
Data and Model versions remain Git-owned. The deployment's `schelm.lock`
records its Operator profile and the two finished Package archive pins.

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

### AppOp provision admission

If two AppOp getters provide the default `String` key, ordinary CLI diagnostics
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
`schelm render ./checkout -e test` populates
`Invocation.render` with checkout and environment and uses `Invocation.tool`
for diagnostics. Each request retains its owner backlink to the same Invocation.
Input provenance uses Struct pointers such as `/render/environment`,
`/tool/level` and `/tool/stacktrace`.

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
    Operation <|-- OpsInvocation
    CheckoutOperation <|-- ResolveInvocation
    CheckoutOperation <|-- RenderInvocation
    CheckoutOperation <|-- SchemasInvocation
```

`ToolScope.stacktrace` records the explicit request. `showStacktraces()` combines
that request with the selected level, and the same policy applies before a Model
exists when parsing fails. The host binds the validated operation to a typed
handler. The checkout's `schelm.yaml` is read by the selected service as a
separate `GitOpsDescriptor` Model.

## Operations workbench

Run `resolve` and review the deployment's `schelm.lock` once before using the
workbench. Every command uses the selected deployment's lock and verified local
Operator cache, with the same embedded or standalone Operations project and
Operator profile as render. Add `--deployment orders` to select
`deployments/orders/schelm.yaml` in a shared checkout.

```sh
# When starting from an embedded Operations project
schelm ops init ./gitops
# When the selected Prod Environment YAML is missing
schelm ops template ./gitops -e prod
# After the selected Models have been authored
schelm ops validate ./gitops -e prod
schelm ops schemas ./gitops
schelm ops ide ./gitops --editor vscode
schelm ops ide ./gitops --editor intellij
```

- **Validate** completes the selected Environment and its listed shared and
  stage fragments, applies its optional overlay, and verifies the effective Fact
  inventory. A successful report includes `validated: operations`, the stage,
  Operator profile and effective [Fact inventory handles](../../CONTEXT.md#binding-vocabulary)
  under `factKeys`. The executable Order example reports `auditDatabase`,
  `database`, `messaging`, `network` and `vault`. Application inputs, role assignments,
  joint preparation and renderer output are outside this result.
- **Init** copies an embedded project to `ops.schelm.yaml` for review. Stock
  conventions such as `environments/<stage>.yaml` stay implicit unless the
  embedded plan declares explicit paths. A deployment selects the standalone
  file once you replace its embedded `operations` block with
  `operationsProject: ops.schelm.yaml`. An already selected standalone project is
  reported by path.
- **Template** creates one **missing** YAML Model with a schema-derived field
  outline and an empty mapping. It defaults to the stage's Environment. To
  create a listed group, keyed Fact body or partial overlay instead, pass
  `--file <checkout-relative-path>` for that stage. The project plan supplies
  keyed root identities. Reusing the file in another stage requires the same
  authoring schema. Template creation reserves known render and schema output
  directories, including their staging and backup paths. Fill in the
  applicable fields before running validation.
- **Schemas** writes the generated `ops-schemas/` directory beside the selected
  deployment descriptor. It includes the original Operator schema resources,
  partial stage schema when used, and checkout-relative `associations.yaml`.
  Schema export verifies data and schema ownership, plus compiled overlay
  metadata where selected. Runtime role, factory and Model checks run under
  `ops validate`. Use the top-level `schelm schemas` for the whole deployment.
  The generated output reserves sibling staging and backup paths under the
  [directory publication contract](../runtime/PUBLICATION.md).

Run `ops schemas` before using the printed editor associations. Open the checkout
root as the workspace or project. For VS Code, review and add each printed
modeline at the top of its named YAML file. Replace an existing schema modeline
if the file already declares one. For a conventional stage path, use the
comment for files in the indicated checkout-root-relative pattern. The Red Hat
YAML extension resolves the schema relative to each YAML file. A JSON project
file is listed with its schema for manual association. For IntelliJ IDEA, use
the printed **Schema file**, **File**, and **File path pattern** values in
**JSON Schema Mappings** and select the draft declared by each schema. Both commands print to stdout
and leave editor settings under your control.
[Red Hat YAML modelines](https://github.com/redhat-developer/vscode-yaml#using-a-modeline)
[JetBrains JSON Schema mappings](https://www.jetbrains.com/help/idea/json.html#create-a-custom-json-schema-association)

The [executable authoring example](src/test/groovy/io/schelm/cli/SchemaExportSpec.groovy)
covers these commands in **author and validate Operations from a reviewed
deployment lock without Application bytes**.
