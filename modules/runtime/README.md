# Schelm runtime

The independently published `io.schelm:schelm-runtime` at the Engine version loads
verified prepared Package member JARs, selects concrete Schema roots, completes/binds Models
and invokes the current `ApplicationPackageRenderer`. It depends on the published
API, which owns `RenderOutput`, `ArtifactSnapshot` and JDK-only artifact/provenance value types.
Packages return deferred `RenderOutput`; the runtime applies [postprocessing](POSTPROCESSING.md),
forms artifacts and runs every required check before returning a snapshot.

## Render a selected deployment

`RenderRuntime.render(...)` receives two `PreparedProduct` values from verified outer descriptors,
the complete stage Environment, Application and optional assignment sources,
the stage key and `PackageRenderContext`, and returns `ArtifactSnapshot`.
There is one signature and one invocation path. The context's renderer and target
artifacts must match the exact owners in the outer descriptor. The renderer's
actual defining code source is then checked against that owner before instantiation;
a caller cannot override outer ownership through a contradictory context. Runtime
supplies its selected loader to the Package, closes that URL loader and restores
TCCL after successful or failed input/preparation/render/check work.

The [distribution boundary](../../docs/contracts/package-distribution.md) retrieves
and verifies exactly two completed products and matching requirements and offers for
the original shared contract JARs before execution. The [GitOps adapter](../cli/README.md)
selects the deployment, stage and Operations profile. The [Order adapter](../../examples/order/RENDER-JOURNEY.md) owns its explicit
outer Script/target owner selection and complete checked bundle. Worker and Keycloak return
artifacts through the same current contract. The CLI owns the one-YAML-artifact
stdout boundary and rejects incompatible result shapes without discarding output.
With directory output it uses the generic [staging publisher](PUBLICATION.md) to
replace the complete generated destination.

Generic [planning](RENDER-PLANS.md), [execution](RENDER-EXECUTION.md) and
[artifact/check contracts](ARTIFACTS.md) remain independent of concrete Application,
Environment and Kubernetes types. Scripts receive actual completed source objects,
not reconstructed Models. Trusted code can still cause arbitrary side effects;
URL closure/TCCL restoration does not promise class unloading or sandboxing.

Use the [authoritative qualification](../../docs/agents/validation.md) with Java 21,
normal caches and a clean isolated Maven repository. Its separately compiled
[Java runtime consumer](../../integration/java-consumers/runtime/build.gradle) uses real
Package archives/Models and checks repeated calls, renderer/target artifact and class
identities, intended failure phases, source identity/value stability and cleanup.

## Inspect selected Operations

Use [`OperationsInspection.inspect`](src/main/groovy/io/schelm/runtime/OperationsInspection.groovy)
after admitting the exact Application and Operations Packages as verified
`PreparedProduct` values and selecting the checkout files for one deployment
and stage. `OperationsSources` carries the selected Environment, overlay and
Fact fragments. Pass the selected assignment file, or `null` when the
deployment has no assignments. Pass the Application Model file, the checkout
root, the declared-input selections keyed by input name, and the stage.

```java
PreparationCompleteness.Report report = OperationsInspection.inspect(
        application, operator, operationsSources, assignmentFile, applicationFile,
        checkout, inputSelections, stage);
PreparationCompleteness.Assessment assessment = report.assessment();
```

- `SATISFIED` means the declared scope was resolved with the available evidence.
- `INCOMPLETE` means inspection found a known blocker, even if some evidence is pending.
- `PARTIAL` means some evidence is pending or unverified and no known blocker was found.

The host completes declared inputs, Operations, assignments and the Application
once in one Package class space. It closes the loader and restores the thread
context class loader on success or failure. Package linkage and Model completion
failures during inspection surface as `ModelRenderFailure` with their owning
phase. Checkout selection and Package verification belong to the caller.

Inspection skips selected view construction, the preparer and the renderer.
The report leaves joint preparation and checks, imperative demand and rendering
unassessed. Ordinary Model completion may execute trusted authored Groovy code
and runs without a sandbox.

For callers with their own admitted class space, `PreparationCompleteness.admit`
followed by `declarations(stage)` reads compiled declarations and member
metadata without completing Models. `PreparationCompleteness.inventoryOnly`
reports supplied inventory evidence when the Application scope is unavailable.
The [runtime documentary test](src/test/groovy/io/schelm/runtime/OperationsInspectionSpec.groovy)
“inspection and render complete the same declared LINK and use the exact original Package types”
gets `SATISFIED`, observes one completion per selected Model and verifies loader
cleanup. The [finished-Package documentary example](../../qualification/fixtures/PreparationCompletenessDocumentaryTest.groovy)
“Inspect compiled Orders and Records inputs before delivering any originals”
exercises declaration-only and inventory-only evidence.
