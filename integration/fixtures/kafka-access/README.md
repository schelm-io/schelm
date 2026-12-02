# Neutral Kafka Supplier qualification

This independently built fixture exercises Supplier-owned Kafka Topic
management and access through published Application and Operator Packages.

`supplier-schema` retains the distinct semantic Kafka Schema and useful
write/read/read-write subtypes. `application` consumes that library and the
published API/Operator Schema. `application-package` independently assembles a
complete Application product with `renderer: {script: {}}`, declared maintained
targets and a declared typed `SourceEnvironments` definition. The platform loads
that complete Environment YAML; there is no renderer-owned adaptation or overrides
file. The fixture has no custom renderer class or resource coordinator.

One small Application Script uses the standard Supplier's `SupplierKafkaProjection`
and `SupplierRender`. The producer copies the exact explicitly selected helper
from the finished unchanged standard Supplier JAR into its authoritative render
plan. The CLI loads the product with the independently assembled Operator product.
The ordinary Package verifier checks role ownership, original JAR/text bytes,
SBOM membership and repeat assembly.

The neutral input declares a managed DLT, external exact read reference, external
read-prefix and managed read-write control Topic. Default management is MANAGED,
default pattern LITERAL. The Model selects EXTERNAL/PREFIX explicitly; partition
defaults belong to the Supplier's concrete fields. Operations supplies exact
physical name maps (shared in test, application-qualified in prod), deployment
client/group names, metadata and (in prod) an existing credential Secret reference.
There is no second naming algorithm.

`expected.json` is a fixed independent oracle: every effective ACL tuple contains
resource type/name/pattern, operation and host, including consumer-group Read.
`check.py` compares actual packaged CLI test/prod output, exact created Topics,
configuration names, credentials, labels and annotations. External references
have no partition count and produce no KafkaTopic. Original pinned Strimzi and
Kubernetes definitions validate the actual CLI output offline. The exported
Application JSON Schema accepts the Model and rejects invalid enum tokens and
nonpositive partitions. Cross-field requirements are runtime checks, qualified
by API/projection tests and four actual CLI rejection controls. The typed complete
Environment input is validated against its exported authoring schema as well.

`sharing-expected.json` adds fixed expectations for one managed plus one external
reference, multiple external references, and literal/prefix selectors with the
same text. All three run through both standard shared and application-qualified
naming via the actual CLI. Each journey compares exact resource selection,
credentials/metadata and effective ACL tuples. The oracle also requires one emitted
ACL declaration per resource type/name/pattern/host identity, with no repeated
operations. The original-schema validator checks all 32 actual output documents.
Projection tests additionally cover qualified/shared fallback, incompatible
partitions, competing managed declarations, aliases and host/type/pattern boundaries.

The main [qualification runner](../../../qualification/qualify.sh) builds/checks this
separate product and runs its CLI journey with an isolated Schelm Maven repository.
For focused feedback after prerequisite producer publications:

```sh
./gradlew check
bash qualify.sh /absolute/schelm-cli.jar /absolute/new-evidence-directory
```

Use Java 21 and the same `-Dmaven.repo.local` as the producers; set
`SCHELM_TARGETS_PYTHON` to the original-schema validator environment.

This fixture and the Order/Worker renderers support exactly one Kafka Domain
and one resolved client per Application. It proves no multi-Domain/client
Operations scope or cross-Domain aggregation. Domain paths, Model provenance,
Kafka service binding and physical Topic/client identity remain distinct.
