# ScHelm Kubernetes rendering

This host module provides the descriptor-selected `ScriptPackageRenderer`,
explicit Package Script preparation/execution, shared Kubernetes/Strimzi
projections and the generic YAML serializer used by class renderers such as
Keycloak. It depends on API, runtime and target-yaml; Application and Supplier
Schemas remain separately published inputs.

Script mode registers only the declared exact target classes through their
public Klum factories, validates target-owned scope metadata and forms one
checked YAML bundle. Class renderers implement the same deferred RenderOutput
contract and retain concrete responsibilities. `KubernetesYamlRenderer` uses the
shared [manifest emitter](https://github.com/schelm-io/schelm-manifests/blob/main/README.md#readable-multiline-string-output):
suitable LF-only multiline Strings automatically become literal blocks with exact
chomping, other String values stay quoted/escaped, and `renderAll` retains final
value LF across document boundaries. The superseded Worker resource
coordinator has been removed.

Supplier-specific semantic Fact resolution belongs in Supplier projections.
The reference Supplier library composes the existing topic/user/ACL projections;
Application config-entry mapping remains with each Application. See the
[Script renderer contract](../../docs/contracts/script-package-renderer.md),
[Order journey](../../examples/order/RENDER-JOURNEY.md), and
[postprocessing contract](../runtime/POSTPROCESSING.md).

Use Java 21 and this build's Wrapper. Publish API, runtime and maintained target
support/library/backend first, using the same isolated Schelm Maven repository.
The [full qualification](../../qualification/qualify.sh) enforces that order and
qualifies final CLI output against the pinned offline contracts.

Standard Kafka projections use independent management, pattern and effective access.
See the [Topic contract](../api/README.md#kafka-topic-responsibility-and-access)
for managed/external defaults, invalid combinations and shared physical identities.

For one resolved client, the user projection emits one ACL entry per exact resource
type/name/pattern/host identity, unioning operations in first-seen order. Literal
and prefix selectors or different hosts/types remain distinct; no prefix
subsumption or cross-Domain/client aggregation is performed.
