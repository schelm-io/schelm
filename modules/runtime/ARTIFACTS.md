# Named artifacts and independent checks

The artifact API consumes a successful [ContributionLedger](RENDER-EXECUTION.md) in memory. Java/JDK-only
artifact, contribution and source value contracts are published in `api`; the
engine lives in `runtime`. YAML/Kubernetes adapters live in target-yaml and depend
on API/support, not Script execution. The [Order integration](../../examples/order/RENDER-JOURNEY.md)
returns contributions and deferred formation/check policy through the Package contract.
The runtime [postprocesses](POSTPROCESSING.md) first, then returns a complete checked `ArtifactSnapshot`. Bundle/scope policy belongs to Order, and the CLI owns stdout policy.

## Host assignment and snapshots

```java
import io.schelm.artifact.*;
import static io.schelm.artifact.ArtifactFinalizer.Assignment.*;

// Contribution positions are zero-based positions in this exact ledger.
ArtifactSnapshot snapshot = new ArtifactFinalizer().finish(ledger, List.of(
    single(0, "deployment.yaml"),
    bundle("topics.yaml", List.of(1, 2), new YamlBundle())));
```

`YamlBundle` is `io.schelm.targets.yaml.YamlBundle`; it is an adapter,
not a runtime dependency. The [compiled Java host](https://github.com/schelm-io/schelm-manifests/blob/main/integration/java-consumer/src/main/java/io/schelm/targets/example/KubernetesRenderHost.java)
shows finalization followed by the independent Kubernetes check. Assignment
lists belong to the caller; there is no driver grammar or implicit selection.
They must cover **every contribution exactly once**. Unknown, repeated or
missing positions fail before any bundler runs. A standalone assignment has
one member; a bundle has at least one. An empty ledger plus empty assignments
produces a valid empty snapshot. There is no empty-bundle placeholder.

Final artifact order is assignment order; bundle member order is the explicit
member list order, independent of path sorting. Each artifact contains a
normalized relative path, bare type/subtype media type, finished String and
all actual member origins. The collections are copied and unmodifiable. No
completed target or Model is retained or changed. Standalone content passes
through exactly, without parsing or newline conversion. Media type parameters
and malformed media types are rejected; supported bundling formats are narrower.

BundleFormat is the small trusted format seam. It receives only ordered finished
ContributionContent values and returns text/media type plus one ordered,
nonoverlapping half-open String range per member. The finalizer assigns the
actual member origins to those ranges; the adapter does not invent origins.
Ranges use UTF-16 offsets in final output, not source locations. Generic core
checks range bounds and count; format semantics remain the adapter's contract.
Artifact.originsAt uses known spans, falling back to all declared origins when
no precise mapping exists. Caller-constructed or rewritten artifacts can use
`new Artifact(path, mediaType, content, origins)` without spans; every document
then retains all declared origins. Preserve precise spans only when they still
address the new content. An empty origin list means the caller knows none.
Origins identify real render entry/root/contribution frames, never inferred
Model fields or source lines.

## Portable lexical destination policy

Both Artifact construction and finalization normalize paths without accessing
the filesystem. Backslash and slash are separators; `.` is removed and `..`
pops one prior component, rejecting escape above the root. Absolute/UNC paths,
drive names, empty components, trailing separators and empty results fail.
Components use ASCII letters, digits, `.`, `_`, `-`; trailing dots and Windows
reserved stems (CON/PRN/AUX/NUL, COM1–9/LPT1–9, also before an extension) fail.
Spaces, Unicode, control characters and colon are outside this small policy.
Normalized spelling retains case; conflicts compare ASCII case-insensitively
on every platform. A path also conflicts with an artifact claiming its parent
as a file. No filesystem-dependent case folding, symlink resolution, publication,
containment, atomicity or durability guarantee follows from this lexical rule.

The finalizer forms all deliberate bundles **before** generic destination
checking. Same-path singles are not concatenated. A bundle collides with an
independently addressed artifact on the same normalized path; findings retain
both artifact positions and every member origin. A collision throws CheckFailure
with the full report; invalid path/media/bundle content throws
FinalizationFailure with the selected path, member origins and original cause.
No failed finalization returns an artifact snapshot.

## Checking finished content independently

```java
var report = ArtifactChecks.check(snapshot, List.of(
    new ArtifactChecks.Request<>(new KubernetesDuplicateCheck(),
        KubernetesDuplicateCheck.Inputs.maintainedTargets("test"))));
report.requireValid();

// After caller-owned postprocessing, invoke the exact same checker again.
var changed = new ArtifactSnapshot(List.of(new Artifact(
    "ops.yaml", "application/yaml", processedYaml, knownOrigins)), List.of());
ArtifactChecks.check(changed, List.of(new ArtifactChecks.Request<>(
    new KubernetesDuplicateCheck(), explicitCheckInputs))).requireValid();
```

KubernetesDuplicateCheck is an explicit target-yaml adapter import, too.
Generic `Check<C>` accepts only ArtifactSnapshot and explicit typed inputs C.
No engine, library target, package loader, Environment or rerender is required.
`ArtifactChecks.check` always checks destinations, then requested checks in
caller order. It returns a report, not a checked/approved artifact token.
Only an empty findings list passes. VIOLATION means an observed rule/content
failure; UNCHECKABLE means a required format/identity/context is unavailable.
Both block requireValid. Unexpected adapter exceptions propagate; they never
become a successful report. A check is read-only by contract; immutable snapshot
content cannot be transformed in place. Custom adapters remain trusted code.

Findings include a stable code, status, message, locations and cause where
applicable. Artifact and document positions are zero-based. Source lines are
not synthesized. In malformed bundles where no reliable document/member offset
is available, diagnostics conservatively retain all artifact origins.

There is no rollback of arbitrary earlier Script/backend side effects. Failure
returns no successful checked-artifact result and publishes nothing; it does
not undo authored code. The [directory publisher](PUBLICATION.md) consumes these finished snapshots
and explicit checks independently.

Runtime `check` exercises generic assignment/path/snapshot/check contracts.
The existing target build's normal `check` exercises the adapters and Java host
with maintained Deployment plus zero/one/five KafkaTopics. Both already run in
the artifact-boundary runner/CI; there is no optional new verification task.

## Publish finished artifacts

```java
// Start the command before caller-owned rendering, clearing old staging.
var publisher = new ArtifactPublisher(outputDirectory);
// ... obtain a completed snapshot ...
publisher.publish(snapshot, List.of(
    new ArtifactChecks.Request<>(myTextCheck, explicitInputs)));
```

`ArtifactPublisher` is Java/JDK-only code in runtime, using API artifact contracts.
It accepts any artifact media type and writes finished text as strict UTF-8. It
never invokes the renderer or parses output. Explicit checks run before staging;
the existing `ArtifactChecks` interface is the only checking seam. After full
staging it replaces the complete destination directory, including extra/edited
prior files. Empty snapshots produce an empty destination. The [publication
contract](PUBLICATION.md) defines reserved siblings, stale-staging cleanup,
normal failure preservation and fatal replacement (no rollback guarantee).
Runtime `check` exercises a non-Kubernetes checker, ordinary staging failures
and both directory-rename failure steps; it also compiles/runs a standalone
Java consumer with only the API/runtime JARs (no Groovy, CLI or target libraries).
