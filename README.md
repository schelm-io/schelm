<h1>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/assets/brand/schelm-wordmark-dark.svg">
    <img src="docs/assets/brand/schelm-wordmark-light.svg" alt="ScHelm" width="226" height="73">
  </picture>
</h1>

**Model what your application needs. Reuse how your platform delivers it.**

ScHelm is a domain-driven application configuration and deployment framework
for teams that run many services. In a Spring Boot estate, the same database
and Kafka settings can end up in local profiles, test fixtures and deployment
templates. Platform conventions spread through copied examples, and a change
to a service's dependencies can leave its configuration docs behind.

ScHelm gives those decisions explicit owners. Application teams define typed
requirements such as database access, topics and business settings. Operations
supplies the infrastructure and values for each environment. Supplier authors
encode platform conventions in reusable schemas and renderers. ScHelm combines
those inputs into a validated model that can drive runtime configuration and
deployment output. Kubernetes manifests are one use of that model.

ScHelm builds its Application and Environment models with
[KlumAST](https://klum-dsl.github.io/klum-ast/). Typed schemas keep domain
rules, defaults and documentation together. KlumAST supplies the Builders,
validation and generated JSON Schemas used to author and check concrete Models.

## One Application Package, independent Operations teams

An Application Package can describe a service, a Kubernetes operator
installation or a resource-only integration such as a set of Strimzi
resources. Its version identifies the ScHelm integration. The service binary
or container image has its own lifecycle.

An application team builds once against the Engine API and any shared Fact
contracts it needs. It can test with representative fixtures and publish
without an Operations team's concrete schema or production data. Each team owns
its Environment Schema, file layout, stage inputs and deployment selections.
Supplier authors can publish reusable improvements for each Application to
adopt on its own schedule.

```mermaid
flowchart LR
    S[Supplier Library] --> A[One finished Application Package]
    A --> D1[Team A deployment and lock]
    A --> D2[Team B deployment and lock]
    O1[Team A Operations Package and stage inputs] --> D1
    O2[Team B Operations Package and stage inputs] --> D2
```

See [Package authoring](docs/adopter-journey/package-authoring.md) for the
producer builds and the [independent delivery journey](docs/adopter-journey/independent-delivery.md)
for local upgrades, Fact assignments and replay.
The [GitOps repository guide](docs/adopter-journey/gitops-repositories.md)
shows how to lay out deployment and Operations inputs and select what to render.

Follow [Orders from Supplier Schema to rendered ConfigMap](docs/adopter-journey/database-publications.md#bind-the-records-supplier-twice)
to bind two occurrences of one view to independent Operations YAML.

## Why ScHelm?

- **Application developers and architects** work with PostgreSQL access,
  Kafka read/write permissions and typed settings in the application schema.
  Reuse Supplier types, get compiler feedback when composing schemas, and
  catch invalid deployment inputs during model validation. Export JSON
  Schemas to help people edit YAML and see which inputs are available. Test
  the application's configuration mapping and render logic in its build.
- **Operations teams** maintain shared infrastructure facts for each stage
  across applications. A deployment file can focus on the version and
  application-specific overrides while the shared environment supplies the
  Kafka endpoint or database host. Before promoting a shared Operations Package update,
  [inspect each affected deployment's declared bindings](docs/adopter-journey/independent-delivery.md#4-upgrade-a-shared-operations-package)
  to see which Facts it would select and which requirements are missing or
  still uncertain.
- **Supplier authors** implement, test and version an integration with its
  domain types, naming rules, permissions and renderers. Order and Worker,
  for example, reuse the same Kafka rendering code. Building and maintaining
  a Supplier takes upfront work. The payoff comes when several applications
  can adopt a tested integration and its conventions through a dependency.

## See it in action

Order writes new orders to Kafka, reads processing results, and needs
PostgreSQL access for migrations and runtime queries. These declarations
and their Javadocs come from the [Order schema](examples/order/order-schema/src/main/groovy/io/schelm/order/OrderApplication.groovy).
Imports and other declarations are omitted.

```groovy
/**
 * Concrete application schema for the Order reference application.
 * It declares semantic requirements and contains no Kubernetes resources,
 * secret names, or resolved infrastructure coordinates.
 */
@DSL
class OrderApplication extends Application {
    /** Intrinsic Order runtime configuration, explicitly supplied by the Model. */
    @Required
    @Struct.Required
    OrderConfig config

    /** Kafka interaction contract. */
    @AutoCreate
    OrderKafka messaging

    /** Schema-fixed database access contract. */
    @AutoCreate
    OrdersDatabase database
}

/** Intrinsic runtime configuration owned by the Order application. */
@DSL
class OrderConfig extends ApplicationDomain {
    /** Maximum time for reserving an order before it is released. */
    @Required
    Duration reservationTimeout

    /** Largest order accepted by the application. */
    @Required
    Integer maximumOrderSize
}

/** Messaging contract of the Order application. */
@DSL
class OrderKafka extends Kafka {
    /** Topic to which new orders are written; access direction is encoded by type. */
    @KafkaTopicDefaults(partitions = 8)
    WriteOnlyTopic orderTopic

    /** Topic from which processing results are read; present in every Order schema. */
    @KafkaTopicDefaults(partitions = 4)
    ReadOnlyTopic resultTopic
}
```

Here is the complete [Order deployment values file](examples/gitops/order-model/models/application.acme-order-application.yaml).
It selects an application version, a replica count and the two Order settings.

```yaml
# $schema: ../build/generated/schelm-json-schema/io.schelm.order.OrderApplication.schema.json
version: '1.4.2'
workload:
  replicas: 2
config:
  reservationTimeout: PT30S
  maximumOrderSize: 100
```

The build generates JSON Schemas from the typed input schemas, including
descriptions drawn from their Javadocs. For example, the generated Order
schema describes what `reservationTimeout` and `maximumOrderSize` mean
alongside their input types and constraints. The `$schema` modeline lets a
compatible YAML editor use that schema for completion, inline documentation
and validation. The [Order authoring build](examples/gitops/order-model/README.md)
prepares the path shown above. The CLI can also
[export editor schemas](docs/adopter-journey/build-cli.md#editor-schemas) from
the resolved Packages.

Operations supplies the Kafka and PostgreSQL endpoints through the
[shared Test Environment](examples/gitops/environment-model/models/test.environment.groovy).
The application team controls how those facts and the Order values become
runtime settings. The [Order configuration projection](examples/order/order-config-projection/src/main/groovy/io/schelm/consumer/OrderConfigEntriesProjection.groovy)
renders Spring Boot configuration and puts the contents of `application.yaml`
in one ConfigMap key so the deployment can mount it as a file. This excerpt
shows the test endpoint and application settings; version, stage and topic
settings are omitted.

```yaml
apiVersion: v1
kind: ConfigMap
metadata:
  name: order-service-runtime
data:
  application.yaml: |
    spring:
      kafka:
        bootstrap-servers: kafka-bootstrap.kafka-test.svc:9093
    order:
      reservation-timeout: PT30S
      maximum-order-size: 100
      database:
        host: postgres-test.database.svc
        port: 5432
```

The application owns this YAML mapping, including its application-specific
`order` properties and database wiring. See the [complete rendered ConfigMap](modules/cli/src/test/resources/order/test.yaml).
Worker uses the same file-based approach for its own configuration.

The [Kafka Supplier](libraries/reference-supplier/README.md) applies naming
conventions and renders the KafkaTopic and KafkaUser resources. Two KafkaUser
ACLs from the test output show how the topic types become permissions.
The excerpt omits other ACLs and fields.

```yaml
kind: "KafkaUser"
spec:
  authorization:
    acls:
    - operations: ["Write", "Describe"]
      resource:
        name: "order-service-orderTopic"
    - operations: ["Read", "Describe"]
      resource:
        name: "order-service-resultTopic"
```

Select `prod` for the same Order Model and the
[generated configuration](modules/cli/src/test/resources/order/prod.yaml)
uses production Kafka and PostgreSQL endpoints while keeping the reservation
timeout. The [Order render walkthrough](examples/order/RENDER-JOURNEY.md) shows
the complete fixture and its output.

## Develop and test without a cluster

Test model defaults, required settings, naming and permissions in the build.
The [author testing guide](docs/adopter-journey/author-testing.md) shows how
to exercise the original render scripts and assert on the resulting
configuration and resources without a Kubernetes cluster. This model-level
testing is a central principle of the KlumSuite, explained in KlumAST's
[Why \*aC is not enough](https://klum-dsl.github.io/klum-ast/4.2.1/Why-aC-is-not-enough/).
It complements tests against the actual application and deployment target.

For local application tests, use the projection's `applicationYaml` method to
write `application.yaml` to a build directory with local database and Kafka
inputs. The [executable comparison](integration/reference-render/src/test/groovy/io/schelm/demo/ApplicationYamlRenderingSpec.groovy)
checks that this file has the same bytes as the finished Package's ConfigMap
entry. This repository comparison checks generated YAML and byte identity.
Use your application tests to verify Spring Boot binding and startup.
Point your Spring Boot integration tests to that file with
`spring.config.additional-location`. For deployment, select the target
environment, mount the ConfigMap as a file, and point Spring Boot at the
mounted file. This lets the team exercise its configuration mapping with
the application before testing the cluster deployment.
[Spring Boot externalized configuration](https://docs.spring.io/spring-boot/reference/features/external-config.html)

## How it works

The **Application Package** defines the application's inputs and rendering.
The **Operations Package** defines the concrete Environment Schema and carries
any custom shared Fact contracts the deployment uses. The CLI admits those
contracts by exact artifact. Production reviews the Application pin for the
deployment and the Operations Package pin shared by its Operations context
alongside the authored Models and assignments. A Release Group admits all
selected Package pairs with one Application-side group pin and separately
owned Operations context pins.

Records API and Records Store are built and packaged independently. From the
Records checkout, select and render them together for the `test` stage.

```sh
schelm resolve --release records -s test
schelm render --release records -s test
```

```text
published/releases/records/test/
├── records-api/
│   └── application.yaml
└── records-store/
    └── application.yaml
```

ScHelm keeps each member's Models and Classes isolated, checks the output across
the release, and publishes one complete local directory. Your deployment
tooling applies the manifests. See the [Records GitOps journey](docs/adopter-journey/gitops-repositories.md#admit-and-promote-a-local-release)
and the [CLI release publication reference](modules/cli/README.md#publish-a-release).

- `ops validate` completes the selected Operations Model and strictly checks
  its intrinsic inventory and publications.
- `ops inspect` completes both Models for one deployment and stage. It reports
  declared requirements, the selected Facts and assignments, and pending or
  unverified evidence. Joint preparation and rendering remain unassessed.
- `render` exercises actual Fact binding and joint checks before generating
  output. Review that output before your deployment tooling applies it.

See the [Operations workbench](modules/cli/README.md#operations-workbench)
and [domain vocabulary](CONTEXT.md).

## Build from source

ScHelm is an experimental pre-release project. For a PoC, pick one service
with a shared integration. Try switching environments, then see how much of
the same integration a second service can reuse. Start by
[rendering the Worker example from source](docs/adopter-journey/first-render.md).
With Java 21, the guide takes you from the source checkouts to test and
production YAML, then shows how changing the Model changes the output.

To build and run the CLI on its own, see the
[local CLI build guide](docs/adopter-journey/build-cli.md). To build your own
integration, follow [Package authoring](docs/adopter-journey/package-authoring.md)
and [author testing](docs/adopter-journey/author-testing.md). For contributors,
the [validation guide](docs/agents/validation.md) covers the Engine build
and its checks.

## Repository layout

| Path | Responsibility |
| --- | --- |
| [modules](modules) | SDK, runtime, CLI, generic target support, YAML backend, Kubernetes renderer and test support |
| [tooling](tooling) | Package SBOM/promotion and Gradle authoring plugins |
| [libraries](libraries) | Experimental reference platform Schema and Supplier |
| [examples](examples) | Independent Application, Operations and Model projects |
| [integration](integration) | Independent Java consumers, producers and semantic controls |
| [qualification](qualification) | Staged publication and executable checks |

The root Gradle build owns the Engine modules, tooling and reference platform
Schema. It versions the [KlumCLI library](modules/klum-cli/README.md) and
[ScHelm CLI](modules/cli/README.md) together. The reference Supplier and example builds consume published JARs and
plugin markers. This repository provides generic target support and YAML
rendering. The separately versioned
[schelm-manifests](https://github.com/schelm-io/schelm-manifests) repository
provides curated typed Kubernetes and Strimzi targets and tracks their
provenance.

See the [CLI contract](modules/cli/README.md),
[execution contract](modules/runtime/RENDER-EXECUTION.md),
[domain vocabulary](CONTEXT.md) and [contribution guide](CONTRIBUTING.md).
First-party source is licensed under [Apache License 2.0](LICENSE).


## The name

ScHelm is pronounced like the German word
[*Schelm*](https://www.duden.de/rechtschreibung/Schelm): **[ʃɛlm]**,
roughly “shelm” (rhyming with “helm”). A *Schelm* is a playful rascal or
mischievous trickster.
