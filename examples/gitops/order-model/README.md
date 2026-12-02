# ScHelm Order Deployment Model

## Provided by

Operations provides this project for a concrete Order deployment. It contains
the KlumAST Model scripts that instantiate the Schemas supplied by the ScHelm
API, the Operations Package, and the Order Application Package.

The `models/application.acme-order-application.yaml` supplies the concrete Order values used for this
deployment, such as version, replicas, resource class, timeouts, and topic
settings. `environments.acme-order-environments.yaml` supplies audit-database coordinates and
Kafka deployment overrides for test and production. It seeds fresh, typed
`OrderEnvironment` children from the separate shared `operator/environment-model`.

The shared Environment currently selects SCRAM credential ownership and the
topic, user, and consumer-group naming schemes. Exact per-deployment Kafka
names and an optional existing password Secret belong to this Operations
boundary as well. The file uses `Environment.kafkaDeployments`, keyed by Package
identity. The renderer's `KafkaRenderContext` is a projection of that typed input.
Test uses platform-generated credentials; production references an existing
Secret. The files contain references, not password values.

Its Model test loads the concrete deployment and checks deployment-specific
expectations. General validity remains part of the Schemas supplied by ScHelm,
Operations, and Application Development.

The caller loads the completed shared `EnvironmentProvider` before invoking
`OrderEnvironments.Create.ForBase(shared, scriptFile)`. For YAML the factory copies each named shared Environment before applying its
structured overrides in the same lifecycle. The YAML supplies only values; it
does not encode source references or copy operations.
It does not start an independent factory during its own lifecycle. The
normal file loader then supplies the completed `OrderEnvironment` by identity
after interpreting the Application input and before its lifecycle completes,
through the Package-selected `FromStruct` factory and ordinary closure overlay.
Normal rendering is `order test` or `order prod`; general file layering and CLI
assignment remain separate design work with
[KlumAST #304](https://github.com/klum-dsl/klum-ast/issues/304).

## Position in the flow

```text
Operations Package + Order Application Package
                    ↓
          Order Deployment Model
                    ↓
       ScHelm CLI selection and binding
                    ↓
             Rendered resources
```

Operations owns these concrete instances and chooses the target Environment.
Application Development does not publish this Model with the Application
Package.

## Rough Helm counterpart

The closest Helm counterpart is the release-specific values layer:
`values.yaml`, `values-test.yaml`, `values-prod.yaml`, and the values selected
by a GitOps or deployment pipeline. The Application Package corresponds to the
chart; this project corresponds to the concrete chart installation input.

## Published boundary and IDE use

The directory remains an autonomous Gradle build for IDE and fixture checks.
Its five-file deployment scenario uses loose Groovy/YAML files under `models/` across
the three input directories. It consumes the published Order Schema rather
than a source-project dependency. No Script class is registered in this build,
and the render harness does not depend on the compiled Model artifact.

After publishing the API, Operations Schema, and Application Package, run:

```sh
./gradlew clean check publishToMavenLocal
```

For wrapper-free Model completion after `clean`, run:

```sh
./gradlew materializeKlumDslGdsl
```

Then use **Sync All Gradle Projects** and **Reload All from Disk** in IntelliJ.
The shared Environment's Groovy completion metadata comes from
published Schema artifacts. Both Application and typed Operations YAML use relative
JSON-Schema modeline. These editor mappings do not
select Script classes at runtime; the caller supplies the file and Schema.

## YAML schema association

After publishing the Schema Packages, `./gradlew prepareModelAuthoring` extracts
the generated schemas from the resolved normal JARs into
`build/generated/schelm-json-schema`. `assemble` and `test` also run this task.
The YAML modeline uses a path relative to its own file; no Maven-cache path or
user-specific editor setting is needed. The Application timeout is an ISO-8601
String (`PT30S`), converted by the admitted Duration converter. Groovy input and
its GDSL mapping remain available. JSON Schema checks structure; lifecycle/defaults
and completed validation still run during import.
