# Author a Supplier Library and an Application Package

## Separate the owners

| Owner | First-journey responsibility |
| --- | --- |
| Supplier | Publishes a Supplier Library with reusable semantic Schemas, defaults, constraints, projections and renderer helpers. |
| Application Development | Concrete Application Schema, Supplier composition, application-specific rendering and the completed Application Package. |
| Operations | Concrete Environment Schema, Environment Models, stage and Fact selections, and applicable reviewed pins. Each stage has one Operations Package pin per context and one Application pin per deployment when required or deliberately written. |
| ScHelm | Verified Package consumption, Model construction/binding and the render/postprocess/check/publication pipeline. |

An Application Package can integrate a service, install a Kubernetes operator,
or assemble resources such as configuration and credentials without a workload.
The Package carries the concrete Application Schema and renderer. A service
image or operator binary has its own build and version. The
[Keycloak Application Package](../../examples/keycloak/README.md) shows a
compiled renderer for a service managed by a Kubernetes operator.

## Supplier project

The [Records walkthrough](database-publications.md#bind-the-records-supplier-twice)
shows a Supplier view that consumes its original Model and a Fact, the
Application's Gradle mount selections and the resulting manifests.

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

Publish ordinary thin JARs for the Application build to consume. Use the Engine
Fact types when they express the integration's needs. When independently built
Application and Operations Packages share an additional Fact type, publish it in
a main JAR both producers can compile against. Reuse an existing contract JAR if its dependencies
fit both sides. A renderer-bearing Supplier can keep renderer code in its own
JAR and share just the contract. Application-only Supplier types and renderers
can stay together.
A Supplier Library is a dependency of the Application producer. The checkout
selects the finished Application and Operations Packages. Keep the Engine API
and Operations-owned types outside Supplier JARs.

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
shows a smaller Application using the Engine's Environment and Kafka Fact types.
Map their module names onto your own project, for example:

```text
application/
  app-schema/           concrete Application input contracts
  app-renderer/         completed Model projections and renderer entry point
  app-package/
    src/main/render/    authoritative declared Scripts/helpers, if used
gitops/
  schelm-repo.yaml
  schelm.yaml
  ops.schelm.yaml
  models/
  packages/             finished Application and Operations ZIPs for a local trial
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
  concrete root/preparer/target owners and ordered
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

### Build independently and select the pair at deployment

Publish any additional shared contract JAR first. Then publish Supplier
releases against that contract. An Application build needs the Engine API,
the shared contracts it consumes and its chosen Supplier and target libraries.
An Operations Package build needs the Engine API, the contracts it offers and its own
concrete Environment implementation. Once their respective compile artifacts
are available, both Package builds can run independently.
Operations can build while the Supplier publishes, and an Application can
ship before any concrete Operations Package is built.

For a complete custom-contract producer graph, see the
[`project()` and `prepare_products()` producer declarations](../../qualification/qualify-independent-operations.py).
The Application Package declares `contractRequirements` and passes the actual
consumer `compileClasspath` to `contractCompileClasspath`. If a different
project compiles the consumer, pass that project's configuration. The Operations producer
declares `contractExports` and bundles the original main contract JAR. The
Application bundles its own code and chosen Supplier implementation. Assembly
checks the exact compile artifact against the bundled graph and subtracts that
contract JAR alone from the Application. The two sides use the same defining
JAR at runtime. See the [shared contract declaration and custody rules](../contracts/independent-operations.md#publishing-a-shared-contract).

The [Worker walkthrough](first-render.md#build-the-cli-and-worker-packages)
shows one publication sequence. The Engine build publishes the reference
platform Schema, `io.schelm:schelm-reference-platform-schema`. The
[reference Operations Package producer](../../examples/reference-operator/build.gradle)
bundles that JAR and declares `io.schelm.ops.OpsEnvironment` as its root.
The [Worker producer](../../examples/worker/worker-package/build.gradle) uses
the built-in Engine contracts and the reference Supplier, so it needs no
custom shared contract JAR or reference Operations Package on its classpath.

Follow the plugin's `verifyPackageAssembly` and publication path, including
its SBOM and repeat-assembly checks. Supplier publication makes a library
available to Application builds. Application publication makes the finished
ZIP available to Operations. Each deployment can adopt it at a different
time by updating its selected version and applicable Application pin.

Use ordinary `resolve` to admit the artifacts. Production requires both
applicable pins for a pair. Optional stages can use local selection evidence
for an unpinned role. Use standalone `resolve --operations <context> --write-lock`
for a deliberate Operations pin change and deployment-scoped
`resolve --deployment <id> --write-lock` for an Application pin change.
An Application patch can keep the shared Operations pin. An Operations Package patch can
keep every Application pin while each affected deployment checks the new pair.
For each custom contract, admission matches the contract ID, Class anchors,
exact main JAR coordinate and digest. A publisher's API compatibility claim
does not admit a different artifact. The
[archived CLI check](../../qualification/qualify-independent-operations.py)
builds the example producers and exercises shared-contract admission, multiple
Operations implementations and exact replay. Follow the
[independent delivery journey](independent-delivery.md) to see how teams
adopt each release on their own schedules.

Use the [Order checkout documents](../../modules/cli/fixtures/order)
and [Models](../../examples/gitops/order-model/models) as concrete
input-shape references. Select your actual Package IDs/versions/local locations,
Operations profile and stage paths, Application input, stage Fact assignments
and stable `deploymentId`. Keep
names, namespaces, image references and Secret references consistent across
projections. The Operations Package supplies the concrete Environment Schema, and
the Application carries the Supplier code selected at build time.
