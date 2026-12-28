# ScHelm Worker Application Package

## Provided by

Worker Application Development provides this Package alongside the Worker
process. It contains the small schema and configuration projection that
distinguish Worker from Order.

The Worker requires one JVM workload and one Kafka Domain with a consumed jobs
topic. `WorkerServices` is a separate `DomainProvider`, mounted as `services`;
`application.getAllDomains(Kafka)` exposes its original Kafka instance at
`services/messaging`. It deliberately has no PostgreSQL or HTTP concepts. It consumes the
shared `OpsEnvironment` directly and therefore needs no application-specific
Environment subtype. `WorkerEnvironments` provides a typed input root for
Operations to reuse shared values and add deployment overrides before binding.

## Position in the flow

```text
ScHelm API + Operations Schema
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

`worker-package/build.gradle` declares the Application root, renderer and provided
Operator contract. The shared producer emits trusted Klum-backed `package.yaml`
with exact JAR owners. Worker omits `roots.environment` and uses the Operator's
common Environment type. Thin Schema-JAR metadata remains an incidental resource;
`roots.environments` selects the Supplier-owned complete typed definition, while
`WorkerEnvironments` remains the deliberate typed composition root. Worker uses
the built-in Script renderer and the same Supplier entry helper as Order. See
[the Package contract](../../docs/contracts/package-distribution.md#authoritative-outer-descriptor).

The autonomous build publishes `worker-schema` and
`worker-config-projection`. Its portable GDSL metadata supports
`*.acme-worker-application.groovy` Worker Models and
`*.acme-worker-environments.groovy` Operations input
for optional Groovy inputs in an independent IDE import. The current reference
Models use YAML and the JSON Schemas embedded in the normal Schema JAR;
`prepareModelAuthoring` in the Model project prepares both forms of metadata.

## Nested Environment binding

AutoCreate completes the intrinsic `messaging` Domain. The
[`WorkerPreparer`](worker-config-projection/src/main/groovy/io/schelm/worker/WorkerPreparer.groovy)
mounts `services` and the Supplier selects the original Kafka Fact. Operations
can set `services.messaging` in the Package's Environment assignments.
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
