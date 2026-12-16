# ScHelm

**Describe what your application needs. Render it for the environment where it runs.**

ScHelm helps application and platform teams turn deployment intent into
reviewable YAML. Give an application a typed configuration model that speaks
its language: a worker consumes a jobs topic, and Operations supplies the Kafka
cluster and credentials policy for each environment. Reuse that integration
across applications and keep environment details in one place.

- **Make deployment inputs easier to write and validate.** An application
  defines which inputs it accepts. Export JSON Schemas for YAML editor
  completion and feedback, and validate the completed Model before rendering.
- **Reuse integration code across applications.** A Supplier library can
  provide schemas and render scripts for common needs such as Kafka topics and
  client access. Each application can compose those pieces with its own inputs
  and rendering.
- **Review what goes into a render and what comes out.** The CLI pins the
  Application and Operator Packages by content in `schelm.lock`. Render
  the checkout's Models with those verified Packages and inspect the resulting
  manifests locally or in CI. Your deployment tooling applies the output.

## One worker, two environments

This example is a Kafka worker. Its application team defines the supported
inputs and the jobs topic it consumes. Operations sets the application
version in the [Worker deployment Model](examples/gitops/worker-model/models/application.acme-worker-application.yaml).
Here is the version field from that Model.

```yaml
version: '0.1.0'
```

The same Model uses a different Kafka endpoint depending on the selected
environment. The renderer puts the selected Kafka endpoint and application
version in the worker's ConfigMap. This excerpt shows the output for `test`.

```yaml
data:
  WORKER_APPLICATION_VERSION: "0.1.0"
  WORKER_ENVIRONMENT: "test"
  KAFKA_BOOTSTRAP_SERVERS: "kafka-bootstrap.kafka-test.svc:9093"
kind: "ConfigMap"
```

Select `prod` and the endpoint becomes
`kafka-bootstrap.kafka-prod.svc:9093`. The
[shared environment Model](examples/gitops/environment-model/models/environments.acme-platform-environments.groovy)
supplies both endpoints. The
[Worker environment overrides](examples/gitops/worker-model/models/environments.acme-worker-environments.yaml)
also point production at an existing credential Secret. The Worker example
renders a ConfigMap, a Strimzi KafkaTopic and a KafkaUser.

The [Worker Application Package](examples/worker/README.md) combines the
Worker's schema and ConfigMap projection with
[Supplier code](libraries/reference-supplier/README.md) that
[Order](examples/order/README.md) also uses. The
[Worker checkout descriptor](modules/cli/fixtures/worker/schelm.yaml) shows how
the Application and Operator Packages and the Model files are selected.

## Build from source

ScHelm is an experimental pre-release project. To try the CLI, follow the
[local build guide](docs/adopter-journey/build-cli.md) with Java 21.

To render Worker, follow the
[full source build and qualification](docs/agents/validation.md#one-complete-qualification-path).
That build needs a matching Manifests checkout and the validation tools listed
in the guide. It builds the example Packages and prepares
`modules/cli/build/gitops/worker`. Once that checkout exists, run this from
the Engine repository root and repeat with `--environment prod` to compare
the YAML.

```sh
java -jar modules/cli/build/libs/schelm-cli.jar render modules/cli/build/gitops/worker --environment test
```

When you are ready to build your own integration, follow
[Package authoring](docs/adopter-journey/package-authoring.md) and
[author testing](docs/adopter-journey/author-testing.md). For contributors,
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
