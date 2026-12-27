# Author a Supplier library and an Application Package

## Separate the owners

| Owner | First-journey responsibility |
| --- | --- |
| Supplier | Reusable semantic Schemas, defaults/constraints, projections and renderer helpers extracted from the common Chart. |
| Application Development | Concrete Application Schema, Supplier composition, application-specific rendering and the completed Application Package. |
| Operations | Environment/platform contract, concrete deployment Models, selected Package versions and deployment identity. |
| ScHelm | Verified Package consumption, Model construction/binding and the render/postprocess/check/publication pipeline. |

This separation is about responsibilities, not a requirement for a repository
or module for every row. Workload images and their builds remain independent.

## Supplier project

One possible small layout is:

```text
supplier/
  src/main/groovy/       reusable Klum Schemas
  src/main/java/         ordinary helpers, where useful
  src/main/render/       original render Scripts/helpers, if supplied
  src/test/             Model and helper/renderer checks
```

Use `io.schelm.supplier` from the
[Gradle plugin artifact](../../tooling/gradle-plugin/README.md#render-sources-and-supplier-libraries)
when supplying render text. Declare its entries/helpers explicitly; normal JAR
publication compiles them with project Groovy without executing entry bodies and
packages the unchanged text at the Supplier resource path. Application producers
can select those bytes with `schelmRender.fromSupplier`. Dynamic DSL calls still
need rendering tests.

Publish ordinary thin JARs for the Application build to consume. Split Schema
and client/renderer modules only where the dependency direction warrants it.
Supplier libraries do not become a third runtime Package selected beside
Application and Operator, and should not embed another copy of runtime/API or
Operator-owned types.

The [working Supplier reference](../../libraries/reference-supplier/README.md)
provides reusable Schemas/helpers consumed by two ordinary Application Packages.
The [standalone plugin example](../../integration/external-producers/README.md)
shows the smallest independently published Supplier/private-library graph.
For application-specific compiler/Schema/resource choices, inspect the
[Worker Schema build](../../examples/worker/worker-schema/build.gradle)
and [Order Schema build](../../examples/order/order-schema/build.gradle).

A Supplier may fix a Topic's existence/purpose while exposing appropriate
configuration to Application Development or Operations. Keep configuration
ownership explicit. [DomainProvider](../../modules/api/README.md#domain-discovery)
supports nested Provider discovery. The current reference renderers require one
Kafka Domain; flag a need for cross-Domain aggregation rather than assuming that
renderer capability.

## Application project

The [Order Application](../../examples/order/README.md) is the more
complete Script/target reference; [Worker](../../examples/worker/README.md)
shows a smaller Application using the shared Operations Environment directly.
Map their module names onto your own project, for example:

```text
application/
  app-schema/           concrete Application/Environment input contracts
  app-renderer/         completed Model projections and renderer entry point
  app-package/
    src/main/render/    authoritative declared Scripts/helpers, if used
gitops/
  schelm.yaml
  models/
  packages/             finished Application and Operator ZIPs for a local trial
```

Use one ordinary producer dependency on the Supplier library. Keep
Schema/generated Builders near Groovy, and ordinary orchestration in Java where
appropriate. Test the completed Model and rendering separately. Rendering reads
the completed Model; it does not recreate or mutate its source Builder.

Start with these concrete references instead of inventing an extension API:

- [Order settings](../../examples/order/settings.gradle) and
  [renderer dependencies](../../examples/order/order-config-projection/build.gradle):
  module boundaries, published dependencies and provided target types.
- [Order Package declaration](../../examples/order/order-package/build.gradle):
  concrete root/renderer/target owners, provided Operator identity and ordered
  Script/helper inputs.
- [Order render journey](../../examples/order/RENDER-JOURNEY.md):
  source bindings, local projections, target identity, bundle/check scope and
  actual output limits. Its current output does not include Deployment,
  Service or Ingress; choose the additional targets your Chart really needs.
- [Maintained target examples](https://github.com/schelm-io/schelm-manifests/blob/main/integration/examples/10-resources.render.groovy):
  typed Deployment/Topic construction, conditions and loops. Bind source data to
  local variables before entering delegate-only Model closures.

## Select manifest target libraries

Select the central artifacts that own the target roots your Scripts use. The
modules share one Manifests version.

```groovy
dependencies {
    targetLibraries "io.schelm:schelm-manifests-kubernetes:$manifestsVersion"
    targetLibraries "io.schelm:schelm-manifests-strimzi:$manifestsVersion"
    targetLibraries "example.schelm:example-supplier:$supplierVersion"
}
```

A direct Script imports a maintained target such as
`io.schelm.manifests.kubernetes.networking.Ingress` and authors its payload in
`render(Ingress)`. The directly declared `@TargetResource` supplies the emitted
`apiVersion` and `kind`. See the [core resource example](https://github.com/schelm-io/schelm-manifests/blob/main/integration/examples/core-targets.render.groovy).

For an Application-owned target in the Application JAR, enable
`schelmPackage { ownTargetLibrary = true }`. A target in its own local project
uses `targetLibraries project(':custom-targets')`. The
[local target](../../integration/external-producers/application/src/targetLibraries/groovy/example/app/LocalDeployment.groovy)
and [project target](../../integration/external-producers/application/custom-targets/src/main/groovy/example/targets/ProjectDeployment.groovy)
derive from a maintained Deployment. A fully owned root uses its own Klum
Schema, directly declares `@TargetResource` with its exact identity and scope,
and exposes the matching generated factory and annotated wire fields. Use the
[target support contract](../contracts/package-distribution.md#authoritative-outer-descriptor) to define
the wire fields.

A Supplier can publish the same kinds of own or derived targets in its
ordinary JAR. The Application selects that dependency in `targetLibraries`
and uses its class in a local Script or a Supplier-provided Script. The
[Supplier specialization](../../integration/external-producers/supplier/src/main/groovy/example/supplier/SupplierDeployment.groovy)
inherits wire fields and adds a typed Builder operation. Its
[original Script](../../integration/external-producers/application/src/inherited/render/deployment.render.groovy)
uses the exact Supplier type. The [combined Package example](../../integration/external-producers/application/build.gradle)
selects maintained Kubernetes and Strimzi roots alongside Supplier and
project roots. Their same-version `schelm-manifests-base` arrives as an
ordinary dependency and contributes zero roots, even if explicitly selected.
Each selected defining JAR contributes its own roots to the Package descriptor
and generated GDSL. Native IDE completion requires a separate observation.

An Application or Supplier owns the inner `application.yaml` document and
any hash policy. After validation and serialization, pass the resulting
String to the ConfigMap Builder with `dataEntry('application.yaml', text)`.

## Test the author contract

Follow [Author testing](author-testing.md) for runnable Schema/Model, projection
and original-source render examples, precise dependency roles and fixture ownership.
The guide keeps completed Package/CLI integration as an independent level.

## Assemble the finished product

Use the separately consumable [Gradle Package plugin](../../tooling/gradle-plugin/README.md)
and [minimal external authoring example](../../integration/external-producers/README.md).
It assembles unchanged JARs, authoritative render text, trusted `package.yaml` and
`metadata/sbom.cdx.json`, with explicit bundled/provided ownership and shared
finished-product validation. Declare an explicit Package version and ordinary
repositories; no path into the ScHelm checkout or copied packaging script is
needed. Compilation and JSON Schema/GDSL generation use the normal public Klum
Gradle DSL. Keep the producer graph distinct from workload dependencies.

Publish the engine artifacts and plugin markers. Then use an exact
[manifests checkout](https://github.com/schelm-io/schelm-manifests) to publish
the maintained concrete targets into the same isolated Maven repository:

```bash
manifests=/absolute/schelm-manifests
export ORG_GRADLE_PROJECT_schelmEngineVersion="$(./gradlew -q :printVersion)"
export ORG_GRADLE_PROJECT_schelmManifestsVersion="$("$manifests/gradlew" -p "$manifests" -q :printVersion)"
./gradlew "-Dmaven.repo.local=$schelm_adopter_maven" publishToMavenLocal
"$manifests/gradlew" -p "$manifests" "-Dmaven.repo.local=$schelm_adopter_maven" \
  "-PschelmQualificationEngineVersion=$ORG_GRADLE_PROJECT_schelmEngineVersion" \
  publishToMavenLocal
```

### Minimal Operator producer

The engine build publishes the thin reference platform Schema. Build the
[separate Operator ZIP](../../examples/reference-operator/build.gradle) against
the published Schema:

```bash
./examples/reference-operator/gradlew -p examples/reference-operator \
  "-Dmaven.repo.local=$schelm_adopter_maven" publishToMavenLocal
```

The Schema is `io.schelm:schelm-reference-platform-schema` at the Engine version. The completed
product has ID `reference-ops` and Environment type
`io.schelm.ops.OpsEnvironment`; its local ZIP is
`examples/reference-operator/build/distributions/ops-package-0.1.0-SNAPSHOT.zip`.
Publication also places it under
`$schelm_adopter_maven/io/schelm/ops-package/0.1.0-SNAPSHOT/ops-package-0.1.0-SNAPSHOT.zip`.
The complete-product publication runs the existing assembly verification.

Reuse this contract when its Environment/Fact types fit and the Application is
compiled against that same Schema. Different concrete test/prod values alone
do not require another contract. Define a concrete Operator contract when the
platform needs different shared Fact types or Environment structure.
Application-specific Environment extensions can stay in the Application Schema,
as Order demonstrates; they need not become shared Operations policy.

Build the selected Operator before Applications compiled against it, then publish
the Supplier libraries and Application artifacts into the same isolated
repository. An external producer build must explicitly declare that
repository; use the same `-Dmaven.repo.local` option when following the example
settings. Follow the plugin's `verifyPackageAssembly`/publication path,
including its SBOM and repeat-assembly checks. The normal ZIP is the consumption
contract, regardless of how its producer was built.

Use the [Order checkout descriptor](../../modules/cli/fixtures/order/schelm.yaml)
and [Models](../../examples/gitops/order-model/models) as concrete
input-shape references. Select your actual Package IDs/versions/local locations,
Environment base/overrides, Application input and stable `deploymentId`. Keep
names, namespaces, image references and Secret references consistent across
projections. Do not confuse the concrete Environment type with its typed input
wrapper, or the Supplier dependency with an extra runtime selection.
