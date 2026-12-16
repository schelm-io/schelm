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

The grouping receives the root Worker's selected Environment in OWNER, before
`@FactBinding` selects its `messaging` Fact in AUTO_LINK:

```groovy
@Owner(root = true, converter = { WorkerApplication app -> app.environment })
OpsEnvironment environment
```

OWNER operates on active Builders. Public KlumAST 4.2.1 retargets the concrete
Model parameter in this annotation closure to its generated Builder, so ordinary
typed Groovy property access is sufficient. `KlumBuilder<?>` alone does not
declare the Schema-specific `environment` getter; the previous `InvokerHelper`
lookup was only necessary with that erased parameter type. Explicitly naming
`WorkerApplication_DSL.Builder` fails resolution when it is generated in the same
compilation unit; the Model-typed closure is the supported source-level equivalent.

Transitive `@Owner` lookup follows explicit owner relationships rather than
implicit containment, and would require more Schema plumbing here. Completed
Model ancestor APIs run too late for Fact binding; public `KlumBuilderSupport`
exposes owning declarations, not an ancestor query. The explicit root policy is
therefore the smallest supported choice for the direct Worker/WorkerServices
relationship. It preserves the existing OWNER/AUTO_LINK ordering, original
Domain ownership, selected Environment identity and Fact-binding behavior.

Neither the virtual `services/messaging` path nor the grouping name changes the
Fact name, physical Topic name, Package ID or Operations deployment-input key.

Worker Models can configure the nested Domain directly:

```yaml
services:
  messaging:
    jobs:
      partitions: 3
```

The Worker resource renderer and configuration projection consume the typed
Provider query. This reference projection still requires exactly one Kafka
Domain, including aliases exposed at different paths. Multi-Domain discovery
supplies no Kafka client aggregation or Operations-input scoping policy; those
remain separate work. The packaged CLI exercises this nested Provider with the
same test/production output and a nested Topic configuration override.

## Runtime configuration as a file

The configuration projection renders `application.yaml` with
`spring.kafka.bootstrap-servers` and application-owned `worker` settings.
The runtime ConfigMap contains that exact text under its `application.yaml`
key. Its `worker.messaging.jobs` section retains the Supplier-resolved name
and numeric partition count.

`WorkerConfigEntriesProjection.applicationYaml(application, topicNames)` also
returns the same document for a local application test file. Supply a completed
local Model and the resolved name map, then configure the application's test
launch with `spring.config.additional-location`. The
[executable local-file/ConfigMap comparison](../../integration/reference-render/src/test/groovy/io/schelm/demo/ApplicationYamlRenderingSpec.groovy)
checks the actual finished Package render for test and prod.
