# Prepared execution and regular Groovy Scripts

The execution API
executes the [prepared plans](RENDER-PLANS.md). Generic APIs have no concrete
Application, Environment or Kubernetes types. The [Order integration](../../examples/order/RENDER-JOURNEY.md)
connects execution to the deferred Package contract and [postprocessing pipeline](POSTPROCESSING.md).
Contribution/source value types live in the API; execution implementation lives
in runtime. Packages declare artifact formation and independently callable checks; the runtime applies them after postprocessing.

## Java host and Groovy author

Given a separately compiled Klum Schema `Target` with a `String value` field and
an already completed source Model, a Java host can use:

```java
TargetCatalog targets = new TargetCatalog(List.of(
    new TargetCatalog.Registration<>(Target.class,
        body -> Target.Create.With(body),
        target -> List.of(new ContributionContent(target.getValue(), "text/plain")))));
var frontend = new GroovyScriptRenderer(targetLibraryClassLoader, targets, List.of());
var planner = new RenderPlanner(new RendererCatalog(List.of(
    new RendererCatalog.Registration("groovy-script", List.of(".render.groovy"), frontend))));
var prepared = planner.discover(List.of(new InputRoot("checkout", renderDirectory))).prepare();
ContributionLedger ledger = new RenderExecutor().execute(prepared, Map.of("model", completedSource));
```

Imports are from `io.schelm.renderplan`, `renderexec` and
`renderscript`, plus `java.util` and the caller's target library. The
[Java host test](src/test/java/io/schelm/renderscript/fixtures/JavaRenderHost.java)
compiles and executes this shape against real generated public factories.
Compile the Schema library first: joint-compilation Java stubs do not expose
all members added by the Klum AST transform. The normal target-library
ClassLoader must see Groovy and `RenderScript` as well as the selected library.
Class identity is significant; use the same library context for registration
and compilation, and create a new renderer/prepared plan for a changed context.

An entry `10-example.render.groovy` can author Adhoc projections without another
build or projection JAR:

```groovy
import example.SourceModel
import example.Target

class View { String name }
SourceModel source = model                 // completed source, same object identity
Map projected = [name: source.name]
View view = new View(name: projected.name)
for (int i in 0..<3) {
    render(Target) {
        if (i % 2 == 0) value "${view.name}:$i"
        else value source.name
    }
}
return 'ordinary return values are ignored'
```

`RenderScript` is a Java subclass of ordinary `groovy.lang.Script`, never a
script-wide `DelegatingScript`. Each root delegates through the registered
factory to the actual generated Builder with its normal `DELEGATE_ONLY`
semantics. Capture source values in lexical typed/`def` locals before entering
a root. An unqualified `model.name` inside the Builder does not implicitly
resolve through the Binding; assignment without `def`/type writes a Binding
property and is not lexical capture. Explicit Script access remains possible.
These are runtime name-resolution semantics, not a security boundary or proof
of editor completion/inference. Compiler and authored code are trusted.

The engine copies the supplied Binding namespace per entry and run, and
instantiates a new Script each time. Values are passed directly, without
serialization, cloning or applying a Builder to the supplied Models. Mutable
bound objects, static fields in compiled scripts and host adapter state can
still be shared: arbitrary scripts/backends can mutate them. Fresh namespaces
and Script instances do not promise rollback or isolation of arbitrary code.

### Conditional typed rendering

Use `renderIf(condition, TargetClass) { ... }` to contribute an optional typed
resource. The condition follows ordinary Groovy truth, just like a Script
`if`. A truthy condition uses the same factory and backend as
`render(TargetClass) { ... }` and returns the constructed target. A falsey
condition returns `null` without executing the closure or allocating a render
root or contribution.

For example, with the maintained ConfigMap target registered and
`extraSettings` a map supplied by the caller:

```groovy
import io.schelm.targets.pinned.ConfigMap

renderIf(extraSettings, ConfigMap) {
    apiVersion 'v1'
    kind 'ConfigMap'
    metadata {
        name 'optional-settings'
        namespace 'demo'
    }
    data(extraSettings)
}
```

A null or empty map skips the ConfigMap. Groovy evaluates method arguments
before calling `renderIf`, so put any lookup or other preprocessing that
should run only when the resource is emitted inside the closure.

## Values shared by selected entries

Every call to `RenderExecutor.execute` creates a fresh catalog. A prepared plan
can be reused with different completed Models and Environments. Selected
RenderScripts declare shared values on explicitly typed, top-level locals
through `io.schelm.renderscript.Provides` and `Requires`.

```groovy
// Selected provider
@Requires('standard-supplier/kafka-inputs') KafkaRenderInputs kafka
@Provides('standard-supplier/neutral-config')
NeutralRenderValues config = NeutralRenderValues.complete(metadata, environment, kafka.names, model.config)

// Later selected consumer
@Requires('standard-supplier/neutral-config') NeutralRenderValues config
```

A key uses its exact contract Class and qualified name. A run allows one
provider per qualified name. The contract defaults
to the local type. An explicit `type` allows a narrower provider local or a
wider consumer local. Dependencies are validated before any body runs.
Every requirement needs a unique provider at a strictly earlier descriptor
position. A different Class with the same binary name cannot satisfy it.
An Application can select a replacement provider with the same contract.

Omit the name or use `Requires.DEFAULT_NAME` to select `RunKey.forType(contractClass)`. The default key uses
`type/<binary-name>` for qualified names and `type-bin/<UTF-8 hex of the binary name>`
otherwise. Explicit names follow the qualified grammar, for example
`app/configuration`.

`@Requires` supplies the initializer at the authored declaration. A
`@Provides` local has an explicit initializer and its reference is final.
The object's own type determines whether it can be mutated. Each entry runs
once in selected order. A provided reference becomes available after the
body returns successfully, including completion of its `finally` blocks.
Every declared output must be initialized and nonnull even when unread.
A failed run discards its contributions. Later entries receive the original
references. Artifact finalization follows execution.

Trusted renderer adapters use `ExecutionContext.shared()` for lower-level
Shared Value operations.

## Experimental Canvas projections in RenderScripts

Build a Canvas class with `schelm-projection-compiler` on its producer compile
classpath. Declare default inputs with `@FromBinding` or `@Requires` from
`io.schelm.renderscript`. Both annotations imply `@Donor`. `@FromBinding('model')` reads the completed Model from
that variable and checks assignability to the donor type. `@Requires('facts/replica')`
selects a named shared value whose contract defaults to the donor type. The
donor type must accept an explicitly selected `type`. Omit the name to use
the same default key convention as a Script local. Canvas `from` selects a
source for derived fields independently of the ScHelm keys.

```groovy
@Canvas
class SupplierView {
    @FromBinding('model') Application application
    @Requires Endpoint primary
    @Requires('facts/fallback') Endpoint fallback
    @From({ application.version + '/' + primary.address + '/' + fallback.address }) String route
}
```

In a selected RenderScript, import `io.schelm.projection.Project` and annotate
an explicitly typed top-level local without an initializer:

```groovy
@Project SupplierView view
```

ScHelm checks Binding inputs and collects exact Shared Value requirements
before any selected entry body runs. At the declaration it reads the current
Binding and Shared Values and calls the public `@CanvasConstructor` in donor
order with the original references. Each declaration constructs a fresh
instance. The local is mutable unless declared `final` or combined with
`@Provides`. Use `@Project @Provides SupplierView view` to publish the view
after the entry succeeds. `@Project` on a RenderScript local takes no members.
Import the repeatable `io.schelm.renderscript.DonorSource` to replace a named
donor's source at one declaration.

```groovy
@Project
@DonorSource(donor = 'primary', shared = 'facts/reporting')
@DonorSource(donor = 'fallback', binding = 'reportingEndpoint')
SupplierView reporting
```

Each mapping supplies exactly one `shared` key or `binding` variable. Shared
mappings accept `Requires.DEFAULT_NAME` and an optional `type` that defaults to
the donor parameter type. A mapping can supply a plain `@Donor` or change the
source kind. Unmapped donors need one declared source. A donor with both
declared source annotations is invalid. The effective Shared keys determine
which providers the RenderScript needs. You can also group mappings in
`@DonorSources([…])` on a local. Groovy discards annotations written on
`catch` parameters before ScHelm can validate their placement. Writing a
`@DonorSource` or `@DonorSources` there has no effect.

Mapped sites require the real JVM constructor parameter names. The ScHelm
Supplier and Package plugins emit names for their compiled Groovy sources,
and the selected-entry compiler emits them for entry and helper classes.
Enable parameter metadata when compiling a mapped Canvas in an external
build. Mapped sites refer to authored donor field names, so renaming a donor
also requires updating its mappings. Default-only sites can use a Canvas built
without parameter names.

## Factory and backend adapters

`TargetCatalog.Registration<T>` requires an exact `Class<T>`, a
`Factory<T>.create(Closure<?>)` and a `Backend<T>.render(T)` returning an ordered
`List<ContributionContent>`. Duplicate class registrations and missing adapters
are rejected. No global registry, reflection convention, superclass fallback,
service loading or internal Klum helper is used.

The smallest initial adapter is the lambda invoking public `Target.Create.With(body)`
for an unkeyed concrete Klum root. It completes the ordinary Klum lifecycle and
validation before calling the backend. The host owns correct factory behavior;
`Factory` is deliberately a small trusted adapter, not an independent schema
validator. The returned object must be non-null and of the registered type.
The frontend infers no keys. Keyed/abstract/other root forms without an explicit
supported host adapter are rejected with the target class and root position.
There is no built-in keyed factory adapter in this slice. An independent
`render` call inside an active Klum Builder lifecycle retains Klum's normal
factory rejection; use generated relationship methods for child composition.
Nested authored if/else and loops inside Builders are supported. Existing source
Models never serve as root Builders.

Backends serialize completed targets immediately into finished immutable String
content and a nonblank media type. They may produce zero, one or many outputs.
The engine snapshots the returned list and retains no targets in the ledger.
Media types are metadata, not content validation. Naming, byte/binary output,
resource identity checks, text templates and backend-specific serialization
policies are later work.

## Preparation and execution boundary

`io.schelm.renderplan` remains unchanged and JDK-only.
`PreparedExecution` extends the existing `FileRenderer.PreparedUnit` marker.
After validating the complete plan, the executor calls
`instantiate(Map<String, Object>)` for every selected prepared definition.
Each call receives a fresh Binding map and returns an invocation-owned
`EntryExecution`, with `execute(ExecutionContext)` and empty-default declaration
methods. Groovy Script initializers therefore run for all selected entries
before declarations or ordinary bodies, including Scripts with empty declarations.
The executor collects declarations, validates providers and order, then executes
bodies in final plan order. Compile-only producer validation stops at compilation.

Other frontends use the same seam. An `ExecutionContext` is synchronous and
thread-confined, detaches after its body, and exposes the selected prepared
entry, bindings, root counter and finished-content collection seam.

`GroovyScriptRenderer` compiles during preparation from the captured UTF-8 entry
bytes. Its constructor accepts an explicit list of root-relative Groovy helper
source paths, captured through `PreparationContext`. These class definitions
and the entry compile together in a new per-entry GroovyClassLoader. The
compiled Script class keeps that loader reachable for the prepared unit's
lifetime, including repeated runs and helper lookup deferred until execution.
It is not closed after preparation: Groovy `close()` clears the captured class
cache needed for that lookup. The loader owns no added checkout/library URLs;
there is no separate classloader-management API. Class sources can refer to
one another. Helpers are not automatically selected or executed as entries. The renderer adds no checkout classpath URL and disables
Groovy's automatic source lookup. There is no general import resolver: declare
all helper source dependencies explicitly, including transitive sources, or
use already compiled libraries. A broad entry suffix would still select helpers;
use a distinct entry convention.

Edits/deletion after preparation cannot replace the compiled entry/helper
inputs. Repeated execution uses the same compiled classes and captured bytes;
a new `prepare()` recompiles freshly captured inputs. There is no global
compiler cache. External library/compiler/AST-transform behavior remains the
host's responsibility, under the existing trusted preparation contract. This
is not a complete build-input or sandbox guarantee.

## Contributions, order and failures

`RenderExecutor.execute` executes prepared entries in plan order. Each explicit
root runs its factory then backend synchronously. `ContributionLedger` is the
read-only **pre-bundle** result returned only after every entry succeeds. Each
contribution contains finished `ContributionContent` and an `Origin` with:

- selected `SourceIdentity` (input root, relative path and URI), renderer ID;
- zero-based entry position, root-call position within that entry and
  contribution position within that root;
- target class name.

Origins retain real known frames, without invented source spans or logical
input-field mappings. The prepared entry retains input/dependency snapshots
and digests. Deterministic ordering is plan order, root encounter order, then
backend list order. Arbitrary authored code/backends still control their own
content and iteration determinism.

A later root, serialization/backend or file failure returns no run ledger.
Completed Models and arbitrary side effects are not rolled back. Root failures
invalidate the run even if the Script catches their exception. The first
recorded failure is the reported diagnostic, including when a Script catches a
root failure and subsequently throws another nonfatal failure. Later failures
are not aggregated. Execution errors retain the phase (`EXECUTION`, `INSTANTIATION`, `DECLARATION`, `SCRIPT`, `FACTORY`, `BACKEND`, `SHARED`), selected source,
renderer, entry and root/type where known, and the original cause. Assertions
and nonfatal `LinkageError` failures are framed too, consistently with
preparation; VM errors and thread termination are not caught.
Preparation/compiler errors retain the existing `PREPARATION` frame and compiler
cause. No partial ledger accessor or filesystem publication exists.

The [named-artifact and independent-check API](ARTIFACTS.md) finalizes the
ledger. The [directory publisher](PUBLICATION.md) stages and publishes the
checked result. The [maintained target library](https://github.com/schelm-io/schelm-manifests/blob/main/README.md)
exercises explicit target registration.

## Repeatable checks

From the engine root with Java 21, run `./gradlew :schelm-runtime:check`. The
check runs the planner, generic executor and regular-Script Spock cases and
compiles the Klum fixtures and Java host. See the [planning checks](RENDER-PLANS.md#checks). Follow
[the repository validation guide](../../docs/agents/validation.md) for package
regressions. Hosted CI and editor acceptance are separate verification stages.
