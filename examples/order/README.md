# ScHelm Order Application Package

## Provided by

The Order Application Development team provides this Package alongside the
application. It contains everything that distinguishes Order from other
applications while remaining independent of one concrete deployment.

It currently contains:

- `order-schema`: `OrderApplication`, its Domains, the temporary
  typed validation,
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
convention of one user per Kafka Domain. A Supplier Library may later own that
convention for a family of applications, while an Application Package can
replace it with an explicit client projection or optional linked client when
the application needs a different identity model.

A Supplier Library is a reusable dependency that may contribute base Schema and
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

The file loader completes the Order Model through its ordinary KlumAST
construction and validation. Operations completes the selected Environment
separately. The Package's `OrderPreparer` selects original Facts, prepares the
Kafka Supplier inputs and provides `OrderRenderData` through the default
Shared Value key.
`OrderConfigEntriesProjection.applicationYaml` then creates one application-owned
Spring configuration document. Its `from` method embeds that same text under
`ConfigMap.data['application.yaml']`. Endpoint values come from the selected
Environment; `order` properties and physical topic names remain application
configuration. Numbers stay numbers instead of becoming environment-variable
Strings.

### The same file in application tests

After completing both Models, prepare the same typed view in your test and write
its projection directly to your build directory.

```groovy
import io.schelm.consumer.OrderConfigEntriesProjection
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

def bindings = FactBindings.forPackage(environment, metadata.id, assignments)
def order = new io.schelm.order.OrderPreparer().prepare(metadata, application, environment, bindings)
String yaml = OrderConfigEntriesProjection.applicationYaml(order)
Path directory = Files.createDirectories(Path.of('build/generated-config'))
Files.writeString(directory.resolve('application.yaml'), yaml, StandardCharsets.UTF_8)
```

Here `application` and `environment` are the independently completed inputs. The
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
target and ordered Script/helper selections. The producer emits
`package.yaml` with exact defining JARs. The Operations Package supplies the complete
stage Environment, and Order's preparer selects the shared database and Kafka
Facts for the deployment.

After publishing the Engine and the maintained targets and Supplier into the
same isolated Maven repository, run from this project directory with the
corresponding Engine and Manifests versions. Order's projection tests use the
reference platform Schema as a fixture. The Application Package build uses
the Engine Fact contracts.

```sh
./gradlew clean check publishToMavenLocal
```

Import this directory as one Gradle project so IntelliJ sees both modules. The
Order Schema publishes portable GDSL metadata for external
`*.acme-order-application.groovy` Models. The reference Application input is
YAML and uses the generated JSON Schema from this Package. Operations inputs
use the selected Operations Package's Schema.

See the [Order render journey](RENDER-JOURNEY.md) for the full delivery example.
