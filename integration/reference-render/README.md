# ScHelm Render Demo

## Provided by

ScHelm Product Development maintains this focused Model/projection integration
harness beside the packaged CLI. It proves that independently published
Operations, Application Package and renderer artifacts can render two different
applications from loose model files without a root composite build.

`RenderApplications` performs the visible Package invocation:

1. load the shared `EnvironmentProvider` script from its explicit file path;
2. supply it to the application's typed Operations Environment input and select
   one completed Environment;
3. read the selected Package's descriptor, validate its Application and
   Environment types, and load the Application script through the concrete
   factory with its completed independently completed Environment; and
4. invoke the current Package renderer with selected context and require one YAML artifact for this demo.

Both Order and Worker use their Package-owned Scripts and maintained targets.
Their application-owned projections render the embedded configuration file. Both reuse the same naming, Kafka, ACL and
credential policies, and both return checked artifacts. Gradle supplies explicit
Schema/renderer/target JAR paths and the Operations directory. The harness has no
compiled Model JARs; local GitOps descriptor loading is exercised by the product
CLI's separate executable tests.

## Reuse demonstrated

| Application | Application-owned work | Shared product/platform work |
| --- | --- | --- |
| Order | Typed Order Environment contract, recipe binding and configuration keys | Operations input selection, ConfigMap target, Kafka topics, Kafka user, YAML |
| Worker | Typed base Environment input, recipe binding and configuration keys | the same Operations input selection, ConfigMap target, Kafka topics, Kafka user, YAML |

Worker has no PostgreSQL or HTTP Domain. The shared renderer imports neither
`OrderApplication` nor `WorkerApplication` and contains no application branch.

## Rough Helm counterpart

The closest Helm counterpart is invoking `helm template` for two charts that
share organization values and library templates. Package-specific value
mapping remains in each chart; resource serialization is shared.

## Run the demo

After publishing the producer artifacts, render either application:

```sh
./gradlew run --offline \
  --args='order test'

./gradlew run --offline \
  --args='worker test'
```

Both commands use the same test Environment. Replace `test` with `prod` for
the production Environment.

Physical topic names come from `KafkaFacts.topicNaming` or the Kafka Domain's
`OPTIONAL_LINK` strategy override. The application-owned projections put one
`application.yaml` document in each runtime ConfigMap. Physical names appear at
`order.messaging.order-topic.name`, `order.messaging.result-topic.name`,
`order.messaging.cancellation-topic.name` and `worker.messaging.jobs.name`.
The same `applicationYaml` methods produce local application-test files;
`ApplicationYamlRenderingSpec` compares their bytes to the finished Package's
ConfigMap entry. Numeric settings remain YAML numbers.

`environments.acme-order-environments.yaml` and `environments.acme-worker-environments.yaml` supply typed
Operations values. `Environment.kafkaDeployments` contains user, consumer-group,
Kubernetes resource, metadata and password Secret overrides keyed by Package
identity. `KafkaRenderContext` is derived from those completed values. General
Env-file layering and a schema-typed `--set` adapter are not implemented.
Only the two-argument application/environment path is supported. Both Order and
Worker execute their finished Package Scripts and targets through
`ScriptPackageRenderer`. Their application-owned projections supply the embedded
configuration text; Supplier Scripts continue to author the Kubernetes resources.

`OperationsInputSpec` checks both applications/stages through the actual entry
point, default/explicit identities, Secret references, resource naming, source
immutability, target subtype validation and actionable invalid-input diagnostics.

`KafkaNamingStrategySpec` exercises both Applications and their real Operations
Models, then checks the rendered ConfigMap, KafkaTopic resources, and KafkaUser
ACLs. It covers Fact defaults, locally composed and shared Domain overrides,
context-aware templates, explicit names, and invalid naming decisions.

`OrderEvolutionSpec` exercises the new cancellation topic against unchanged
Operations Models in test and prod. Defaults, partition and naming overrides,
write ACLs, and missing entries in pre-upgrade Explicit tables are covered.
