# ScHelm Order Application Package

## Provided by

The Order Application Development team provides this Package alongside the
application. It contains everything that distinguishes Order from other
applications while remaining independent of one concrete deployment.

It currently contains:

- `order-schema`: `OrderApplication`, its Domains, the temporary
  `OrderEnvironment` extension and `OrderEnvironments` input root, validation,
  defaults, and Package metadata;
- `order-config-projection`: the application-owned assembler, configuration
  projection; the Package selects Supplier RenderScripts/helpers and the built-in renderer.

The [complete CLI render journey](RENDER-JOURNEY.md) describes Package contents,
Operations inputs, target/classloader selection, bundle/check policy and a
reproducible separate-checkout invocation.

The [database assignment example](FACT-ASSIGNMENT.md) shows how Operations
chooses named PostgreSQL Facts for Order and Billing in different stages.

The Application Package defines what Operations may configure and how a bound
Order application becomes deployable configuration. It contains no test or
production values and no concrete Model instances.

The central `config` relationship is `@Required`: Operations explicitly supplies
the block in its Model. Its `reservationTimeout` and `maximumOrderSize` remain
required settings inside that block. Technical Domains keep their existing
automatic creation policies.

The Order 1.1 evolution exercise adds
`cancellationTopic` as a write-only topic, defaulting to two partitions with a
completed-model range of one through four. Existing Operations Models accept
the default without edits. A complete Explicit naming strategy must include
`cancellationTopic`; an old two-topic table produces a diagnostic. The Order
configuration projection exposes the new name and partition count through
`order.messaging.cancellation-topic.name` and
`order.messaging.cancellation-topic.partitions` in `application.yaml`.

Its Kafka Domain declares logical topics and their access direction. It does
not select a Kafka cluster, physical topic or user names, a consumer group, or
credential Secrets. The current shared Strimzi adapter applies the candidate
convention of one user per Kafka Domain. A Supplier Recipe may later own that
convention for a family of applications, while an Application Package can
replace it with an explicit client projection or optional linked client when
the application needs a different identity model.

A Supplier Recipe is a reusable dependency that may contribute base Schema and
conventions to this Package. It is distinct from both the Application
Development team and the resulting Application Package.

## Position in the flow

```text
ScHelm API + Operations Schema
               ↓
      Order Application Package
       ├── Order Schema
       └── Config projection and assembly
               ↓
   Operations Deployment Model
```

The normal file loader applies YAML through the Package-selected `FromStruct`
factory, then supplies one completed `OrderEnvironment` and deployment overrides
through its ordinary Builder closure before the single root PostApply.
`OrderApplicationAssembler` delegates this file path to the shared loader. Its
base-Environment/host/port overload remains a Model-composition helper used by
focused lifecycle/naming tests. The executable uses typed Operations Models. General input composition is tracked by
[KlumAST #304](https://github.com/klum-dsl/klum-ast/issues/304).
`OrderConfigEntriesProjection.applicationYaml` then creates one application-owned
Spring configuration document. Its `from` method embeds that same text under
`ConfigMap.data['application.yaml']`. Endpoint values come from the selected
Environment; `order` properties and physical topic names remain application
configuration. Numbers stay numbers instead of becoming environment-variable
Strings.

### The same file in application tests

After constructing the completed local Application Model and resolving topic
names through the Supplier, write the projection directly to your test build
directory:

```groovy
import io.schelm.consumer.OrderConfigEntriesProjection
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

String yaml = OrderConfigEntriesProjection.applicationYaml(application, topicNames)
Path directory = Files.createDirectories(Path.of('build/generated-config'))
Files.writeString(directory.resolve('application.yaml'), yaml, StandardCharsets.UTF_8)
```

Here `application` is the completed Order Model and `topicNames` is the
Supplier-resolved name map used by the deployment renderer. The
[complete executable example](../../integration/reference-render/src/test/groovy/io/schelm/demo/ApplicationYamlRenderingSpec.groovy)
constructs both inputs and compares the local file to the actual Package
render. This is a YAML and byte-identity check; use your application tests to
verify Spring Boot binding and startup. Use `spring.config.additional-location=file:./build/generated-config/application.yaml`
in the application test launch. This property selects an additional input file;
it belongs in the launch environment or arguments, not inside the generated
file. For deployment, mount the ConfigMap key at the selected file path.
[Spring Boot externalized configuration](https://docs.spring.io/spring-boot/reference/features/external-config.html)

## Rough Helm counterpart

The closest Helm counterpart is the application chart supplied with the
application: `Chart.yaml`, templates, values schema, and application-specific
helper templates. The ScHelm Package expresses these concerns through typed
Schema and projection code. Release-specific `values-test.yaml` or
`values-prod.yaml` files correspond to the separate Operations Deployment
Model.

This boundary supports migration from Helm without modifying the application.
The application supplies the mapping for its mounted configuration. The Order
example uses Spring's `spring.kafka` property and application-owned `order`
properties. Framework-specific database credentials and connection wiring stay
with the application; they are not inferred from host and port alone.

## Build and IDE use

`order-package/build.gradle` declares the Application's concrete roots, renderer,
provided Operator, targets and ordered Script/helper selections. The shared
producer constructs the fixed trusted Klum Schema and emits authoritative outer
`package.yaml`, including exact defining JARs. The specialized `OrderEnvironment`
type is distinct from the `OrderEnvironments` input wrapper. Thin Schema-JAR
metadata remains an incidental authoring/compile resource. See
[the Package contract](../../docs/contracts/package-distribution.md#authoritative-outer-descriptor).

After publishing `api`, `ops-schema`, the maintained target artifacts and
`kubernetes-renderer` with the same isolated Maven repository, run from this project
directory:

```sh
./gradlew clean check publishToMavenLocal
```

Import this directory as one Gradle project so IntelliJ sees both modules. The
Order Schema publishes portable GDSL metadata for external
`*.acme-order-application.groovy` Models and typed
`*.acme-order-environments.groovy` Operations input. These Schema IDs keep the
root selection unambiguous when Worker metadata is available in the same IDE.
The current Application and typed Operations inputs are YAML and use generated JSON Schemas
embedded in this Package; the GDSL mappings remain available for Groovy input.

See `../RENDER-SPIKE-STORY.md` for the end-to-end
ownership story.
