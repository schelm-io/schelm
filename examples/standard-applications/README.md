# Reference Applications

Two fixtures assemble independent Application Packages from the published
[reference Supplier Library](../../libraries/reference-supplier/README.md)
and the Kubernetes/Strimzi target library. The descriptor explicitly selects the
original render entries for each Application. One fixture supplies its own
provider entry. The other selects the Supplier's provider entry.

Publish the engine, manifests and Supplier into one isolated Maven repository
before building these Packages. See the [validation guide](../../docs/agents/validation.md).
