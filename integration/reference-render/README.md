# ScHelm Render Demo

## Provided by

ScHelm Product Development maintains this focused Model/projection integration
harness beside the packaged CLI. It proves that independently published
Operations, Application Package and renderer artifacts can render two different
applications from loose model files without a root composite build.

`RenderApplications` reads the finished outer descriptors and checks the
original members used by its callable classpath. It completes one Operator
Environment with the selected stage key and completes the Application from
its own Model. The callable invoker then uses the Prepared View and original selected
Package Scripts to produce a single YAML artifact. The archived CLI tests
exercise Package pair admission, locks and the verified cache separately.

## Reuse demonstrated

| Application | Application-owned work | Shared product/platform work |
| --- | --- | --- |
| Order | Recipe binding and Order configuration keys | Operations input selection, ConfigMap target, Kafka topics, Kafka user, YAML |
| Worker | Recipe binding and Worker configuration keys | the same Operations input selection, ConfigMap target, Kafka topics, Kafka user, YAML |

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

`test.environment.groovy` and `prod.yaml` supply complete typed stage Environments.
The deployment's optional assignment file selects Facts for its own roles.
`KafkaRenderContext` is derived from the completed stage values and Kafka selections.
The demo accepts the Application and stage as two arguments. Both Order and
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
