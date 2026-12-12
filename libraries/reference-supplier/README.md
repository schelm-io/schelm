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

The Application Package explicitly selects and orders preparation and resource
entries. The Supplier resolves names once, prepares ordered Topic views, then
prepares KafkaUser. Both neutral Applications select `10-neutral.render.groovy`
for ConfigMap, `2-kafka.render.groovy` for KafkaTopic, `3-kafka-user.render.groovy`
for KafkaUser and an optional `20-options.render.groovy`. Their independently
selected configuration preparation shares `standard-supplier/neutral-config` and
hashes the sorted configuration before rendering. Order and Worker use the
same Kafka entries and own their ConfigMap inputs.

An Application can select a local provider in place of
`provide-kafka-topics.render.groovy`. The provider uses `@Provides(value = 'standard-supplier/kafka-topics', type = KafkaTopics)`
when its local has a concrete implementation type.
The reusable Topic entry accepts its ordered `KafkaTopicView` values and calls
the maintained target Builder. A present empty batch emits no Topic. Selecting
the Topic entry without a provider fails during declaration. The optional
neutral entry contributes no output when disabled.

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
