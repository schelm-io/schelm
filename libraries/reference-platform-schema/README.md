# Reference platform Schema

## Provided by

This project is the reference Package provided by the Operations team. It
shows how Operations can extend the ScHelm API with concrete facts and an
Environment shape that Application Development can consume.

It currently provides:

- `OpsEnvironment`, the general Environment available to applications;
- reusable Kafka and PostgreSQL Facts based on the API contracts;
- network and Vault Facts; and
- Operations defaults such as resource-class definitions.

Operations owns platform facts and their meaning. This Package contains no
knowledge of the Order application, temporary Order-only requirements,
application configuration projection, or Kubernetes rendering. The temporary
Order audit-database contract therefore stays in the Order Application Schema
until Operations adopts it as a broadly supported platform concern; its
concrete values belong to the Operations Deployment Model.

## Position in the flow

```text
ScHelm API
    ↓
Reference Operations Schema
    ↓
concrete test/prod Environment Models
    ↓
Application Package materialization
```

In the current demo, the concrete test and production instances live in the
separate Operations-owned `environment-model` build. The Schema and the
concrete instances therefore have independent artifact boundaries while
remaining under Operations responsibility.

## Rough Helm counterpart

The closest Helm counterpart is an organization-owned library chart plus the
shared values conventions that every application chart must understand. The
Operations Schema makes those platform facts and policies explicit without
embedding one application's release values.

## Published boundary

From the engine root, run `./gradlew :schelm-reference-platform-schema:check
:schelm-reference-platform-schema:publishToMavenLocal`. The library publishes
`io.schelm:schelm-reference-platform-schema` with its input schemas and thin
Operator metadata. See the [reference Operator build](../../examples/reference-operator/README.md)
for assembly from the finished published Schema JAR.
