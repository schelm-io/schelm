# Reference Worker Model

The [Worker Application Model](models/application.acme-worker-application.yaml)
uses the published Worker Schema. Worker borrows the Kafka Fact from the
[shared stage](../environment-model). The [Prod assignment](models/worker-prod-assignments.yaml)
explicitly selects the `services.messaging` role for this deployment. Run
`prepareModelAuthoring` to prepare the Application and assignment schemas.

The [Worker checkout](../../../modules/cli/fixtures/worker/schelm.yaml) selects
the finished Packages and the stage's assignment file. See the [Operations
delivery guide](../../../docs/contracts/independent-operations.md).
