# ScHelm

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

## Why evaluate ScHelm?

- **Application developers and architects** work with PostgreSQL access,
  Kafka read/write permissions and typed settings in the application schema.
  Reuse Supplier types, get compiler feedback when composing schemas, and
  catch invalid deployment inputs during model validation. Export JSON
  Schemas to help people edit YAML and see which inputs are available. Test
  the application's configuration mapping and render logic in its build.
- **Operations teams** maintain shared infrastructure facts for each stage
  across applications. A deployment file can focus on the version and
  application-specific overrides while the shared environment supplies the
  Kafka endpoint or database host. Review those settings with the generated
  input schema and use validation diagnostics before producing manifests.
- **Supplier authors** implement, test and version an integration with its
  domain types, naming rules, permissions and renderers. Order and Worker,
  for example, reuse the same Kafka rendering code. Building and maintaining
  a Supplier takes upfront work. The payoff comes when several applications
  can adopt a tested integration and its conventions through a dependency.

## See it in action

Order writes new orders to Kafka, reads processing results, and needs
PostgreSQL access for migrations and runtime queries. Its application team
also defines a reservation timeout as a required `Duration`. Here are
selected declarations from the
[Order schema](examples/order/order-schema/src/main/groovy/io/schelm/order/OrderApplication.groovy),
with other members omitted.

```groovy
@DSL
class OrderApplication extends Application {
    @FactBinding
    OrderKafka messaging

    @FactBinding
    OrdersDatabase database
}

@DSL
class OrderKafka extends Kafka {
    @KafkaTopicDefaults(partitions = 8)
    WriteOnlyTopic orderTopic

    @KafkaTopicDefaults(partitions = 4)
    ReadOnlyTopic resultTopic
}
```

The deployment supplies the settings that can vary for a particular Order
instance. This excerpt from the
[Order deployment Model](examples/gitops/order-model/models/application.acme-order-application.yaml)
sets two application parameters.

```yaml
config:
  reservationTimeout: PT30S
  maximumOrderSize: 100
```

Operations supplies the Kafka and PostgreSQL endpoints through the
[shared environment Model](examples/gitops/environment-model/models/environments.acme-platform-environments.groovy).
The application selects how to expose those values as runtime settings. In
`test`, its [generated ConfigMap](modules/cli/src/test/resources/order/test.yaml)
includes these entries.

```yaml
data:
  ORDER_RESERVATION_TIMEOUT: "PT30S"
  ORDER_MAXIMUM_SIZE: "100"
  KAFKA_BOOTSTRAP_SERVERS: "kafka-bootstrap.kafka-test.svc:9093"
  DATABASE_HOST: "postgres-test.database.svc"
kind: "ConfigMap"
```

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
configuration and resources without a Kubernetes cluster.

For a Spring Boot PoC, you could write a small configuration renderer that
produces `application-develop.yaml` from the same model types and Supplier
integrations. Give it local database and Kafka inputs in your build and load
the generated settings in integration tests. A deployment render can select
the target environment and map those same requirements into runtime settings
and manifests. Your team provides the Spring configuration mapping and build
wiring. The public Order example demonstrates the runtime mapping through a
ConfigMap. Keep cluster-level tests for the behavior that depends on a live
deployment.

## How it works

The **Application Package** defines the application's inputs and rendering.
The **Operator Package** defines the shared platform contract and environment
schema. A **Supplier** publishes reusable types and render code that an
Application Package can include.

```mermaid
flowchart LR
    A[Application schema and deployment values] --> C[Validated model]
    B[Operations environment] --> C
    C --> D[Application and Supplier rendering]
    D --> E[Runtime settings and deployment resources]
```

The CLI records content pins for the Application and Operator Packages in
`schelm.lock`. Review the lock alongside the deployment Model and inspect the
output before your deployment tooling applies it. See the [CLI contract](modules/cli/README.md)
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
| [examples](examples) | Autonomous Application, Operator and Model projects |
| [integration](integration) | Independent Java consumers, producers and semantic controls |
| [qualification](qualification) | Staged publication and executable checks |

The root Gradle build owns the Engine modules, tooling and reference platform
Schema. The reference Supplier and example builds consume published JARs and
plugin markers. This repository provides generic target support and YAML
rendering. The separately versioned
[schelm-manifests](https://github.com/schelm-io/schelm-manifests) repository
provides curated typed Kubernetes and Strimzi targets and tracks their
provenance.

See the [CLI contract](modules/cli/README.md),
[execution contract](modules/runtime/RENDER-EXECUTION.md),
[domain vocabulary](CONTEXT.md) and [contribution guide](CONTRIBUTING.md).
First-party source is licensed under [Apache License 2.0](LICENSE).
