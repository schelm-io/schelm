# ScHelm Reference Operations Model

## Provided by

Operations provides this project as the concrete shared platform input for the
reference deployment. It materializes the named test and production
`OpsEnvironment` instances consumed by several applications.

This project owns the packageless `models/environments.acme-platform-environments.groovy`. It does not contain an Order or
Worker Application Model. Separating it from those Models prevents a second
application from depending on Order merely to select the same Environment.

## Position in the flow

```text
Reference Operations Schema
            ↓
Reference Operations Model
   test / prod Environments
            ↓
Application-specific assembly
```

## Rough Helm counterpart

The closest Helm counterpart is the organization or stage values layer shared
by several releases, such as registry, Kafka cluster, resource, network, and
credential policy values.

## Published boundary

Gradle compiles and can publish this fixture for build/IDE qualification.
The deployment harness reads the script file directly through
`ModelFileLoader.load(EnvironmentProvider, file)`. It consumes no compiled
Environment Model artifact and needs no Script class name or `topLevelScript`
declaration in this build.

## IDE metadata

The `api` artifact publishes the `*.acme-platform-environments.groovy` mapping to
`EnvironmentProvider`, so it is the only `klumGdsl` selection here.
`ops-schema` supplies the concrete Schema types through the normal Schema
dependency; it does not publish a GDSL variant.

Run `./gradlew materializeKlumDslGdsl`, then sync Gradle and reload files in
IntelliJ to refresh the generated editor metadata.
