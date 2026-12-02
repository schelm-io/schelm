# Entry selection and prepared plans

The planning and preparation API
implements the renderer design.
The [execution API](RENDER-EXECUTION.md) supplies a regular-Script frontend;
[Order](../../examples/order/RENDER-JOURNEY.md) uses it through the current
artifact-returning Package/runtime contract.

Java 21 `io.schelm.renderplan` implementations live in runtime;
`InputRoot`/`SourceIdentity` value contracts are published in API alongside
contributions and artifacts. These packages use only JDK types, with no concrete
Application, Environment, KlumAST or Kubernetes dependency.

## Minimal API

```java
InputRoot packaged = new InputRoot("package", Path.of("package/render"));
InputRoot checkout = new InputRoot("checkout", Path.of("checkout/render"));
RendererCatalog catalog = new RendererCatalog(List.of(
    new RendererCatalog.Registration("example-script", List.of(".render.groovy"), scriptPreparer),
    new RendererCatalog.Registration("example-text", List.of(".txt.gtpl", ".yaml.gtpl"), textPreparer)
));
RenderPlanner planner = new RenderPlanner(catalog);
RenderPlan plan = planner.discover(List.of(packaged, checkout));
PreparedPlan prepared = plan.prepare();
```

The two preparers above are host-provided `FileRenderer` implementations, not
shipped Groovy engines. `FileRenderer.prepare(InputSnapshot, PreparationContext)`
returns renderer-owned state implementing the `FileRenderer.PreparedUnit`
marker. The planning marker remains JDK-only; executable units additionally
implement
`renderexec.PreparedExecution`, which instantiates a fresh executable for each invocation. See [execution and Script authoring](RENDER-EXECUTION.md)
for the concrete frontend, target adapters and contribution ledger. Preparers must
not execute the entry as part of parsing/compiling it. They are trusted code;
compiler/plugin side effects cannot be rolled back or sandboxed by this API.

An explicit caller uses the same path:

```java
RenderPlan explicit = planner.plan(List.of(
    new SourceSelection(packaged, "10-workloads.render.groovy", "example-script"),
    new SourceSelection(checkout, "30-summary.txt.gtpl") // infer from filename
));
PreparedPlan prepared = explicit.prepare();
```

`RenderPlan.entries()` exposes immutable ordered `Entry(source, rendererId)`
descriptions. A `SourceIdentity` retains the caller's root ID, real root
directory, normalized relative path and real source URI. The plan pins the
selected registrations, so it cannot accidentally prepare against a different
catalog. `PreparedPlan.entries()` retains the same ordering, the renderer ID,
captured entry, captured dependencies and the renderer's prepared unit.

## Matching and selection rules

* Registration IDs match `[a-z][a-z0-9.-]*` and are unique within the catalog.
  The caller owns their stability across runs. There is no global registry,
  service loading, parser probing, default renderer or built-in suffix list.
* Suffixes are literal, nonblank, case-sensitive **basename** suffixes, not
  globs. A registration may list several suffixes. Matching several suffixes
  of one registration still selects one renderer. Matching two registrations
  is an error when the file is selected, even if one suffix is longer or an
  explicit renderer ID was supplied. Registration order gives no precedence.
* Explicit selections must match their named renderer's filename convention.
  A renderer ID cannot force a helper or arbitrary unsupported filename into
  the plan. Unknown IDs, unsupported names and ambiguous matches fail during
  planning, before any renderer preparation. Discovery ignores unmatched files.
* Discovery recursively visits roots in declared order, sorting each root by
  Java `String.compareTo` on normalized `/`-separated relative paths. This is
  case-sensitive, locale-independent order, not numeric/natural-name sorting.
  Explicit selection keeps caller order. Empty selections are valid.
* Roots are additive. Equal relative names in different physical directories
  remain separate entries. No override/replacement policy is introduced.
  Reusing a root ID for different real directories is an error.
* Root-relative paths may normalize `.` and `..` internally, but must remain
  nonempty and contained in the real root. Existing regular files are required.
  Roots resolve to real directories. Discovery does not traverse directory
  symlinks; selected file symlinks are allowed only within the real root.
  Real-file identity (`Files.isSameFile`, including symlinks and hardlinks)
  detects duplicate selection, including overlapping roots and path aliases.
  Both selected origins and renderer IDs appear in the duplicate diagnostic.
  Filesystem case behavior follows the host filesystem.

Only registered entry conventions run through preparation. Helper/projection/
asset folders have no special names or automatic execution semantics. If a
host registers an overly broad convention such as `.groovy`, it selects every
matching file, including helpers. Use distinct entry conventions.

## Snapshot and dependency policy

Planning identifies files but does **not** freeze their bytes. Each `prepare()`
invocation has a new in-memory snapshot scope and proceeds sequentially:

1. Capture **all selected entry bytes**, in plan order, before invoking any
   preparer. Detect changed real source identities (for example retargeted
   symlinks) and missing entries. A content edit between planning and this
   capture is included. Failure here invokes no preparer.
2. Give each renderer its captured `InputSnapshot`. It must parse/compile these
   bytes, never reopen the entry. `source()`, `bytes()` (defensive copy) and
   `sha256()` (lowercase SHA-256 hex) describe the same captured input.
3. The renderer discovers and declares its dependencies by calling
   `context.capture("helpers/Names.groovy")` during preparation, with paths
   relative to that entry's input root. This returns the same snapshot shape.
   The renderer must also capture transitive imports and assets; there is no
   generic Groovy import resolver or automatic directory/classpath snapshot.
4. A dependency is read at its first capture. Captures of a known root/path
   reuse it, even if the file is subsequently edited/deleted. Canonical source
   URIs share captured bytes across entries/roots/aliases in this invocation;
   each returned snapshot retains its root-relative provenance. A dependency
   that is also a selected entry uses the bytes already captured in step 1.
   Hardlink paths with different canonical URIs have separate dependency
   captures. Dependency lists retain first-declaration order per entry and
   coalesce repeated normalized root/path declarations.
5. Contexts are synchronous and thread-confined. Close each context after its
   renderer returns or fails. Later captures
   through a retained context fail. Return `PreparedPlan` only when every unit
   succeeds and is non-null. A later failure returns no partial plan. The
   renderer's internal side effects or retained objects are not undone.

Edits before a dependency's first capture are included; edits afterwards cannot
change its captured bytes, digest or well-behaved prepared unit. A second
`prepare()` recaptures the current inputs. There is no cross-run cache/skip
protocol. The immutable lists and defensive byte arrays do not freeze arbitrary
renderer-owned prepared state.

This is **not an atomic filesystem snapshot**: concurrent writes during file
reads, newly added files after discovery and undeclared renderer I/O are outside
the guarantee. Callers should keep input trees stable during planning and
preparation. Preparers must consume captured dependency bytes, retain them or
compile from them, and avoid deferred filesystem reads. External libraries/
compiler configuration remain host/renderer-owned inputs. This contract is not
a security boundary or complete build-input reproducibility claim.

`RenderPlanException` retains `phase()` (`CATALOG`, `PLANNING`, `PREPARATION`)
and the original cause. Source failures include root/path and selected renderer
where known; dependency errors additionally name the dependency request.

## Checks

From the engine root with Java 21, run `./gradlew :schelm-runtime:check`.
The [complete qualification](../../docs/agents/validation.md) also exercises
finished products and the CLI.
