# Schelm CLI

The CLI resolves and verifies Packages, renders from pinned local archives and
exports packaged editor schemas. A Klum Schema supplies the Picocli CommandSpec.
One FromStruct call constructs the command tree before the CLI verifies the selected request and binds its handler.

## Authoring commands

The private [CLI Schema](../cli-schema/src/main/groovy/io/schelm/cli/invocation/InvocationSchema.groovy)
declares each command on the root. The field `RenderInvocation render` registers
the `render` verb and exposes its request through the command Cluster. Existing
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

`schemas <checkout>` is the smallest root command for this single operation; it
accepts the common diagnostics/help/version flags and no Environment or output
option. It writes a flat, generated `<checkout>/schemas/` directory, independent
of the caller's working directory. Stdout stays empty; quiet suppresses the success
notice. Missing lock or local pinned archive fails with status 6 and advice to run
`resolve`; export never retrieves a product or refreshes the lock. Ordinary lock,
archive integrity, materialized-byte and root-owner checks precede extraction.
No selected Package class, Model, renderer or Script runs, and no schema is compiled
or regenerated.

The exact root-owner JAR and its explicit `roots.<role>.schemas` list select the
resources under `META-INF/schelm/json-schema/`. In particular, typed override roots
are declared by their real packaged names; they are not inferred from an Application
class name. The export also includes the executable's descriptor schema and the
trusted API's EnvironmentProvider and KafkaDeploymentInput root/body schemas.
Names and UTF-8 bytes are preserved. The bounded reference check covers KlumAST's
same-document `$defs` pointers at generated schema locations; literal defaults and
examples are opaque. See the [reference semantics and producer ownership contract](../../docs/contracts/package-distribution.md#authoritative-outer-descriptor) for the qualified subset and its limits.
Missing resources and filename conflicts identify the Package/version and JAR;
there is no classpath lookup or fallback to another private JAR. Keycloak's current
Packages publish no authoring schemas and cannot use this command until their
producer declares/packages them.

For the Order checkout, YAML files can use these first-line associations:

```yaml
# schelm.yaml
# $schema: ./schemas/io.schelm.cli.GitOpsDescriptor.schema.json
```

```yaml
# models/application.acme-order-application.yaml
# $schema: ../schemas/io.schelm.order.OrderApplication.schema.json
```

```yaml
# models/environments.acme-order-environments.yaml (typed overrides)
# $schema: ../schemas/io.schelm.environment.OrderEnvironments.schema.json
```

Worker uses `io.schelm.worker.WorkerApplication.schema.json` and
`io.schelm.worker.WorkerEnvironments.schema.json` in the same layout.
For a YAML base Environment provider, use
`../schemas/io.schelm.api.EnvironmentProvider.schema.json`. That packaged
schema marks its abstract Environment map unsupported; it does not validate concrete
Ops fields. The exported `OpsEnvironment.schema.json` shape includes the keyed root,
whereas `io.schelm.ops.OpsEnvironment.builder-body.schema.json` describes
the keyless body under a named Environment. Do not associate an entire provider or
typed override document with that body schema. The API's KafkaDeploymentInput body
schema has the same root/body distinction. Existing unsupported-constraint metadata
is preserved; export does not turn structural editor validation into lifecycle
validation. Actual editor completion/navigation still needs editor acceptance.

The entire checkout `schemas/` directory is ScHelm-owned generated output. Every
successful export replaces it **in full**, including stale files and subdirectories
of any extension. It must not contain manually maintained files; keep authored
schemas and other authored inputs elsewhere. Ownership follows this reserved
directory contract, never a filename-extension heuristic or a per-file manifest.
Publication uses the existing complete-directory staging/backup publisher and fatal
fatal publication semantics. The parent must exist. Declared Model/render inputs and all
publication paths remain protected against overlap with the checkout, its cache
and reserved siblings; symlink/file destinations and retained backups retain the
existing publisher rules. Failed extraction preserves the previous directory.
`prepareGitOpsFixtures` uses the executable's `resolve` and `schemas` commands for
both sample checkouts, rewriting the copied YAML modelines to this layout.

`models.environments` selects a complete Environment definition using the
trusted Package's `roots.environments` (Application before Operator), or the
platform EnvironmentProvider when no concrete definition root is selected.
`models.overrides` is optional; when present, the runtime applies it through the
Application's declared `roots.overrides` and the existing copy/overlay lifecycle.
See typed Environment inputs. Schelm binds the named
Environment when loading `models.application`, then renders the completed
Application. Without `--output`, `render` writes one completed YAML artifact
to stdout. Diagnostics use stderr. Use the authoritative [exit-status catalog](../../docs/reference/exit-status.md)
for numeric triggers, output guarantees and shell/CI retry examples. Fatal promotion
returns **20**; failed backup cleanup after commit returns **21**.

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
  environments: ../../shared/environments.yaml
  inputs:
    topicCatalog: generated/topics.json
```

Input names, types, defining JARs and source requiredness belong to the Package;
the checkout cannot select JVM classes or adapters. Each selected file is a
UTF-8 YAML (`.yaml`/`.yml`) or JSON (`.json`) mapping, decoded strictly and
constructed with the fixed trusted Klum Schema. Paths are explicit local paths
relative to `schelm.yaml`, including shared `..` paths, independently of cwd.
Unknown names, missing required selections, missing files, invalid data and
unsupported formats fail before rendering/publication. Optional inputs may be
omitted; an omitted LINK must remain null. Null/false/zero/empty values are not
silently turned into missing data; the Schema decides admission and meaning.

The selected completed Environment and completed inputs are bound before authored
Application operations. The Application Schema owns semantic adaptation through
normal Builder helpers or lifecycle hooks; rendering consumes the completed
semantic Model. An invariant catalog import needs no extra Operations command.
`schemas` exports declared input authoring resources from their exact owner JARs.
Data and Model versions remain Git-owned; `schelm.lock` still pins only the two
finished Package archives. There is no data fetch, cache or new lock format.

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
ScHelm supplies its commands, diagnostics and handler bindings. The standalone
launcher explicitly installs the KlumCLI process logging preset. Help and version use
that grammar without constructing a Model or creating services. For a command,
matched arguments and diagnostics populate one command tree. The matched command
name stays in the CLI and selects the corresponding typed request from the
`commands` Cluster. For example, `schelm render ./checkout -e test` populates
`Invocation.render` with checkout and environment and uses `Invocation.tool`
for diagnostics. Each request retains its owner backlink to the same Invocation.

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
    Operation --> Invocation : owner backlink
    Operation <|-- CheckoutOperation
    Operation <|-- PromoteInvocation
    CheckoutOperation <|-- ResolveInvocation
    CheckoutOperation <|-- RenderInvocation
    CheckoutOperation <|-- SchemasInvocation
```

`ToolScope.stacktrace` records the explicit request. `showStacktraces()` combines
that request with the selected level, and the same policy applies before a Model
exists when parsing fails. The host binds the validated operation to a typed
handler. The checkout's `schelm.yaml` is read by the selected service as a
separate `GitOpsDescriptor` Model.
