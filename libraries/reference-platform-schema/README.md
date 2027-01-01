# Reference platform Schema

## Provided by

This library supplies the concrete Environment Schema bundled by the
[reference Operations Package](../../examples/reference-operator/README.md).
Applications such as Order and Worker consume the Engine's shared Fact types.

It currently provides:

- `OpsEnvironment`, the general Environment available to applications;
- Kafka and PostgreSQL Fact fields using the Engine's built-in types;
- network and Vault Facts; and
- Operations defaults such as resource-class definitions.

Operations owns this Schema and the authored platform Facts. The Order
Application owns its own preparation and application-specific checks. Its
audit database assignment selects a Fact from the reference Environment.

## Position in the flow

```text
ScHelm API
    ↓
Reference Operations Schema
    ↓
concrete test/prod Environment Models
    ↓
Selected deployment and joint preparation
```

In the current demo, the concrete test and production instances live in the
separate Operations-owned `environment-model` build. The Schema and the
concrete instances therefore have independent artifact boundaries while
remaining under Operations responsibility.

## Rough Helm counterpart

The closest Helm counterpart is an organization-owned library chart plus the
shared values conventions that every application chart must understand. The
Operations Schema makes those platform Facts and policies explicit.
Application release values belong to each deployment.

## Published boundary

From the engine root, run `./gradlew :schelm-reference-platform-schema:check
:schelm-reference-platform-schema:publishToMavenLocal`. The library publishes
`io.schelm:schelm-reference-platform-schema` with its generated input schemas.
See the [reference Operator build](../../examples/reference-operator/README.md)
for assembly from the finished published Schema JAR.
