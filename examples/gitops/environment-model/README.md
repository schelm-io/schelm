# Reference Operations Models

This project supplies complete Test and Prod documents for the published
`OpsEnvironment` Schema. The files hold registry, Kafka, PostgreSQL, network,
Vault and resource-class settings shared by Order and Worker.

The [Test YAML](models/test.yaml) and [Test Groovy](models/test.environment.groovy)
express the same stage. The [Prod YAML](models/prod.yaml) supplies its own
sizing and credential references. The deployment selects the document and
passes the stage key to KlumAST.

`prepareModelAuthoring` prepares the generated schemas and the API's
`*.environment.groovy` completion descriptor. YAML stage payloads use the
Operator's `OpsEnvironment.builder-body.schema.json`.

See the [Operations delivery guide](../../../docs/contracts/independent-operations.md).
