# Keycloak Application Package

This reference build keeps thin Schema and renderer compile artifacts and assembles a complete
`keycloak-package` ZIP from published Schelm dependencies. A separate
`keycloak-operations-package` ZIP supplies the fixture Environment. The packaged
CLI consumes exactly these two products in a separate GitOps checkout after
`resolve` admits both ZIPs. Prod uses explicit Operations and Application Package pins.

The application selects a Keycloak version and a semantic resource class.
Operations supplies the replica count, namespace, hostname, TLS Secret name,
external PostgreSQL endpoint, credential Secret references and Operator
version. The base Environment provides CPU and memory policy for the resource
class. The renderer emits a single native `Keycloak` resource. The [test](native/test.yaml)
and [production](native/prod.yaml) native manifests are hand-authored
references for the same inputs.

Keycloak's Operator and CRDs have their own installation lifecycle. The
ScHelm Operations Package in this fixture supplies Environment types and the
shared input contract. Platform operators would install the upstream
Operator separately and provision the database and Secrets before applying
the instance manifest. [Keycloak Operator deployment guide](https://www.keycloak.org/operator/basic-deployment)

## Pinned upstream contracts

| Keycloak image | Upstream Operator bundle | API used by the package |
| --- | --- | --- |
| `quay.io/keycloak/keycloak:26.4.7` | [26.4.7 Kubernetes resources](https://github.com/keycloak/keycloak-k8s-resources/tree/26.4.7/kubernetes) | `k8s.keycloak.org/v2alpha1` |
| `quay.io/keycloak/keycloak:26.6.4` | [26.6.4 Kubernetes resources](https://github.com/keycloak/keycloak-k8s-resources/tree/26.6.4/kubernetes) | `k8s.keycloak.org/v2beta1` |

These releases provide an API-version transition for the experiment. The
26.6.4 CRD still serves `v2alpha1`. This package qualifies only matching
server and Operator versions from the table. That restriction is package
policy. [Keycloak upgrade guide](https://www.keycloak.org/docs/26.6.4/upgrading/index.html)

[upstream.sha256](upstream.sha256) pins the upstream Operator deployment and
the Keycloak and RealmImport CRDs. The renderer uses the Keycloak CRD
contract. Realm import is outside this instance fixture. The upstream files
are fetched for local validation under the Keycloak project’s Apache 2.0 license
([26.4.7](https://github.com/keycloak/keycloak-k8s-resources/blob/26.4.7/LICENSE.txt),
[26.6.4](https://github.com/keycloak/keycloak-k8s-resources/blob/26.6.4/LICENSE.txt)).
The repository contains the pins and hand-authored examples.

## Reproduce the artifact checks

Use Java 21, `curl`, `shasum`, kubeconform v0.7.0 and the Python validator from
the [validation guide](../../docs/agents/validation.md). Fetch the pinned upstream
files, then invoke the single full qualification runner. It independently builds
Keycloak and all current producers in the correct order, including maintained
target support/library/backend before Kubernetes helpers, in a clean isolated
Schelm Maven repository.

```sh
export JAVA_HOME="$(/usr/libexec/java_home -v 21)"
export SCHELM_TARGETS_PYTHON=/absolute/validator/bin/python
upstream="$(mktemp -d)"
while read -r checksum file; do
  mkdir -p "$upstream/${file%%/*}"
  curl -fsSL "https://raw.githubusercontent.com/keycloak/keycloak-k8s-resources/${file%%/*}/kubernetes/${file#*/}" \
    -o "$upstream/$file" || exit 1
done < examples/keycloak/upstream.sha256
bash qualification/qualify.sh /absolute/new-results "$upstream" /absolute/schelm-manifests
```

The full runner invokes this Package's focused `qualify.sh` with its freshly built
executable and verified local contracts. That focused subroutine compares complete
native manifests and uses only offline schemas; it is not another producer-build
qualification path. The current renderer returns deferred `RenderOutput`; runtime postprocessing adds
[deployment ownership](../../modules/runtime/POSTPROCESSING.md) before artifact formation/checks, with
an explicit namespaced Keycloak scope and the resource's Operations-supplied
namespace. No maintained Keycloak target generator or historical Package support
is introduced.

The checks cover both Environments on both pins, a server upgrade with the
old Kubernetes Operator version still selected, and a coordinated version change. The old
CRD lacks a served schema for `v2beta1`. A separate negative check supplies
a string for `spec.instances` and exercises the new CRD's type assertion.

The producer test verifies that Test and Prod borrow their original target Facts and resource-class definitions.

These are artifact checks. A live exercise would verify installation and
reconciliation, database connectivity and migrations, Secret existence and
TLS, ingress, and readiness at the selected replica counts.

## Package boundary

The Application compiles against the published `schelm-keycloak-contract` and
the Engine API. Its preparer selects a `KeycloakDeploymentFact` from the stage
assignment file and checks the target version and sizing. The Operations Package bundles
the original shared contract JAR and supplies its own compiled target and
Environment. Each producer declares the original generated authoring schemas
for its root.
