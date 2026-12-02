# Reference Supplier

This independently built library publishes concrete typed Environment/neutral
Application Schemas, a compiled shared Kafka projection and explicitly selected
Supplier render text. Compiled reusable code stays in `src/main/groovy`; original
Scripts/helpers live in `src/main/render`. The
[Supplier plugin](../../tooling/gradle-plugin/README.md#render-sources-and-supplier-libraries)
validates each declared entry with its helpers, then packages those exact bytes
under `META-INF/schelm/supplier/`. Applications select text with `fromSupplier`;
validation classes stay under `build/` and do not enter the published library. `sync-service` and `api-service` are separate finished
Application ZIPs using that library, not an additional runtime Package role.

The final Application Package descriptor declares the execution sequence. This
recipe requires preparation, `10-neutral.render.groovy` for the ConfigMap,
`2-kafka.render.groovy` for topics and the user, and the optional
`20-options.render.groovy` entry. Paths and numeric prefixes are advisory.
`api-service` uses the Supplier's preparation entry. `sync-service` selects
its local `main.render.groovy` before the same Supplier consumers. Both complete
the Application and Supplier settings before hashing the sorted configuration
tree and registering the shared `NeutralRenderValues` snapshot. Both preparation
entries declare the same key with `provides()`. The unchanged configuration and
Kafka consumers declare that key with `requires()`. The selected preparation
entry must precede them. The optional
entry contributes zero output when disabled and needs its value when enabled.
Order and Worker continue to use the combined helper with their own projections.

The [shared-value contract](../../modules/runtime/RENDER-EXECUTION.md#values-shared-by-selected-entries)
explains eager, lazy and entry-produced values. The author tests also exercise
a workload that references the ConfigMap and carries the owner's hash in a
container environment value, along with a network entry and explicit selection
of an Application workload replacement.

The authoritative [full qualification](../../qualification/qualify.sh) builds this
library and both products between Ops and Application consumers, then uses the
packaged CLI in independent GitOps directories. Java 21 and this build's Wrapper
are required. Pass the same isolated `-Dmaven.repo.local` to producers/consumers.

Fast author feedback lives in [SchemaSpec, ProjectionSpec, RenderSpec and ModelFilesSpec](src/test/groovy/io/schelm/supplier).
The [author testing guide](../../docs/adopter-journey/author-testing.md) gives
copyable setup/commands, the typed catalog Builder probe, fixture ownership and
the exact in-process versus completed-Package boundary. `check` executes these
cases through the existing qualification runner. `io.schelm.author-testing`
opts this build into the qualified test lane and derives the tested original
source directory lazily from `schelmRender.sourceDirectory`.

Ordinary `java-test-fixtures` publishes the Supplier-owned `AuthorModels`, sample
Environment/Application YAML resources and projection-input Schema beside the thin
library. Fixtures retain this library's version, with no runtime Package role.
The [independent Application test build](../../integration/external-producers/author-tests)
consumes the published variant and resources; the integration harness also uses
that variant instead of compiling this checkout's fixture sources. Main runtime,
finished products and their SBOMs exclude fixtures and test mechanics.

See [the renderer contract](../../docs/contracts/script-package-renderer.md) and
typed Environment/naming contract.

## Published boundary

From the engine root, publish the engine, plugin markers and manifests as
described in the [validation guide](../../docs/agents/validation.md). Then
build and publish the Supplier and its test fixtures:

```sh
./libraries/reference-supplier/gradlew -p libraries/reference-supplier \
  -Dmaven.repo.local=/absolute/repository check publishToMavenLocal
```

[Sync Service and API Service](../../examples/standard-applications/README.md)
assemble complete ZIPs from that published library.
