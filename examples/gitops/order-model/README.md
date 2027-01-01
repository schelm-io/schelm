# Reference Order Model

The [Order Application Model](models/application.acme-order-application.yaml)
uses the published Order Schema. Its Joint Preparer selects database and Kafka
Facts from the independently completed [shared stage](../environment-model).
Run `prepareModelAuthoring` to prepare the Model's generated schema and Groovy
metadata.

The [Order checkout](../../../modules/cli/fixtures/order/schelm.yaml) selects
the finished Application and Operations Packages. See the [Operations delivery
guide](../../../docs/contracts/independent-operations.md) for shared project
configuration, deployment locks and stage selection.
