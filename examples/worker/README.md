# ScHelm Worker Application Package

## Provided by

Worker Application Development provides this Package alongside the Worker
process. It contains the small schema and configuration projection that
distinguish Worker from Order.

The Worker requires one JVM workload and one Kafka Domain with a consumed jobs
topic. `WorkerServices` is a separate `DomainProvider`, mounted as `services`;
`application.getAllDomains(Kafka)` exposes its original Kafka instance at
`services/messaging`. Worker uses the Engine `Environment` and shared Kafka Fact types.
Operations declares the Stage and the deployment can select
different assignments for each stage.

## Position in the flow

```text
ScHelm API + Supplier
               ↓
      Worker Application Package
       ├── Worker Schema
       └── Config projection and assembly
               ↓
      Worker Deployment Model
```

## Rough Helm counterpart

The closest Helm counterpart is a second, smaller application chart that uses
the same organization values conventions and common Kafka templates as Order.

## Build and IDE use

`worker-package/build.gradle` declares the Application root, joint preparer
and Script renderer with their original owners. The autonomous build publishes
`worker-schema` and `worker-config-projection`. Its Model GDSL supports
`*.acme-worker-application.groovy`. The current reference Models use YAML and
the JSON Schemas embedded in the Schema JAR. The Operations Package producer owns and publishes
the Environment authoring schema.

See [independent Operations delivery](../../docs/contracts/independent-operations.md).

## Nested Environment binding

AutoCreate completes the intrinsic `messaging` Domain. The
[`WorkerPreparer`](worker-config-projection/src/main/groovy/io/schelm/worker/WorkerPreparer.groovy)
mounts `services` and the Supplier selects the original Kafka Fact. Operations
can assign `services.messaging` to a Fact key in the deployment's stage
assignments. See the [Prod assignment](../gitops/worker-model/models/worker-prod-assignments.yaml).
The checked nested view supplies original topic objects and resolved names.
The nested Domain remains independently authorable:

```yaml
services:
  messaging:
    jobs:
      partitions: 3
```

## Runtime configuration as a file

The configuration projection renders `application.yaml` with
`spring.kafka.bootstrap-servers` and application-owned `worker` settings.
The runtime ConfigMap contains that exact text under its `application.yaml`
key. Its `worker.messaging.jobs` section retains the Supplier-resolved name
and numeric partition count.

`WorkerConfigEntriesProjection.applicationYaml(view)` also returns the same
document for a local application test file. Prepare the view from the completed
inputs, then configure the application's test
launch with `spring.config.additional-location`. The
[executable local-file/ConfigMap comparison](../../integration/reference-render/src/test/groovy/io/schelm/demo/ApplicationYamlRenderingSpec.groovy)
checks the actual finished Package render for test and prod.
