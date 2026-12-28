# External Gradle producer example

These newly authored, neutral builds are independent of the ScHelm checkout.
Copy this directory elsewhere and configure ordinary plugin/dependency
repositories in each `settings.gradle`. No root composite or checkout packaging
scripts are involved. The plugin and ScHelm dependencies must already be
published to the chosen repository; local controlled publication is sufficient.
External production/Plugin Portal publication remains a separate decision.

| Build | Responsibility / versions |
| --- | --- |
| `supplier` | Ordinary reusable Klum Schema, Java helper and validated raw render text, with transitive Java `private-leaf`; thin artifacts `5.1.0`. Defines the selected target in the inherited-target example. |
| `operator` | Platform Schema thin JAR `2.4.0`, independently versioned Operator Package `3.2.0`. Generates full and Builder-body schemas. |
| `application` | Application/typed override Schemas and Java renderer thin JAR `9.0.0`; complete Application Package `1.2.0`; consumes published Supplier and Operator compile contracts. |
| `gitops` | Concrete Operations Models, late workload image identity, selected Package pair and normal CLI checkout. |

Use Java 21 and one isolated local Maven repository. Set the two Gradle
properties below to the exact Engine and Manifests versions in the
[qualification receipt](../../docs/agents/validation.md). Run the Wrappers
from this example directory in this order:

```sh
export ORG_GRADLE_PROJECT_schelmEngineVersion="$selected_engine_version"
export ORG_GRADLE_PROJECT_schelmManifestsVersion="$selected_manifests_version"
supplier/gradlew -p supplier -Dmaven.repo.local=/absolute/repository check publishToMavenLocal
```

Then:

```sh
operator/gradlew -p operator -Dmaven.repo.local=/absolute/repository \
  check publishToMavenLocal --configuration-cache
application/gradlew -p application -Dmaven.repo.local=/absolute/repository \
  check publishToMavenLocal --configuration-cache
```

Repeat the two producer commands to inspect actual configuration-cache reuse.
`check` generates and independently verifies repeat products. Normal Maven Publish
also gates the `completePackage` ZIP on verification. The examples configure an
ordinary file repository named `qualification`; use
`publishAllPublicationsToQualificationRepository` to exercise it, or replace
`publishing.repositories` with your approved publication destination. Thin and
Package POMs have separate coordinates and semantics. GDSL remains a separate
classifier publication; editor acceptance is a separate check. The combined
Operator build generates its existing thin `package.properties` from the
authoritative plugin inputs; it has no manually duplicated id/version/type
resource. Independently built Operator Schema libraries retain explicit
compile-contract validation.

The Application declares `packageVersion` independently of `project.version`:

```groovy
schelmPackage {
    artifactId = 'example-application-package'
    packageVersion = providers.gradleProperty('packageVersion').orElse('1.2.0')
    descriptor = [kind: 'application', preparation: [mode: 'trivial'], id: 'example-service',
        roots: [application: [type: 'example.app.ServiceApplication'],
                overrides: [type: 'example.app.Overrides']],
        renderer: [type: 'example.app.ExampleRenderer'],
        scripts: [directory: 'render', entries: ['main.render.groovy'], helpers: ['prefix.groovy', 'SupplierPrefix.groovy']],
        provided: [operator: [id: 'example-ops', version: '3.2.0']]]
}
```

The Supplier uses `io.schelm.supplier`, declares two independent
entries with legal repeated Adhoc class names and a shared helper, and publishes
their original bytes in its ordinary JAR. Entry bodies contain a deliberate
execution canary: compilation must not run them. `SupplierRenderSourceSpec`
executes original `src/main/render` text through the production compiler with
test-only Bindings, reusing an unchanged prepared plan with fresh Scripts for
individual executions. Validation classes are absent from its test classpath. The Application imports
`SupplierPrefix.groovy` with `schelmRender.fromSupplier`; its concrete renderer
compiles that inspected helper at runtime. Finished output stays fixed. The
qualification adds syntax/import negatives, text invalidation, source/resource
path overrides, exact/missing/literal/nested Supplier selections, collisions,
Package descriptor authority, configuration-cache reuse and absence of validation
classes. Prefix consumption is tested with the override set after `fromSupplier`.

Compilation, root/body-root selection and GDSL mappings use the normal public
Klum Gradle DSL. The examples explicitly put generated schemas into the thin
Schema JAR. Public Schema dependencies use ordinary `api` declarations, so the
separately published thin JAR exposes its public Supplier/Operator types to Java
compile consumers. The qualification gate compiles such a consumer using only
the Application thin coordinate and its normal transitive API metadata.
The Package plugin derives matching root resource declarations from
that finished JAR and verifies exact names/owners through the existing final
product gate. It does not create another Schema generator or change workload
configuration. The deliberately unresolvable `workload` configuration proves that
unrelated workload dependencies are outside the selected producer graph.

To consume the results, copy the two `build/distributions/*.zip` products to
`gitops/packages/`, then use the normal packaged CLI:

```sh
java -jar /absolute/schelm-cli.jar resolve gitops
java -jar /absolute/schelm-cli.jar render gitops --environment test
java -jar /absolute/schelm-cli.jar schemas gitops
```

The Supplier-owned `Settings.springConfig` uses native `@Struct.RawData` on an
exact `Map<String,Object>`. The Application uses the existing `ManifestYaml`
emitter twice: the completed subtree becomes Spring YAML text, then that String
is placed in ConfigMap `data['application.yaml']`. Nested values, exact admitted
numbers, literal dotted keys, empty containers and multiline Strings survive
reparsing. This contract does not alter String-only environment/config Maps.
See the authoring contract.

The output ConfigMap contains the caller's independent image `:42`, the typed
Operations override `west`, and a value obtained through the Supplier's transitive
private Java library. The exported schemas include the explicit Application,
Override and Operator resources, while the Supplier's undeclared private schema
is not discovered. [`../qualify-gradle-plugin.py`](../../qualification/qualify-gradle-plugin.py)
executes this artifact boundary plus cache/input/publication/negative controls.

### Supplier target inheritance

The [Deployment RenderScript](application/src/inherited/render/deployment.render.groovy)
uses the Supplier's `matchWorkload` helper and its nested Builder's `startAtZero`
helper. The [ConfigMap RenderScript](application/src/inherited/render/config-map.render.groovy)
uses the maintained ConfigMap directly. Both calls author payload and derive
their root identity from the concrete type's `@TargetResource`.
The excerpt uses the `pod` closure defined in the Deployment script.

```groovy
Map<String, String> identity = [app: 'inventory']
render(SupplierDeployment) {
    metadata { name 'inventory'; emptyAnnotations() }
    matchWorkload(identity) {
        startAtZero()
        paused false
        template {
            spec(pod)
        }
    }
}

render(ConfigMap) {
    metadata { name 'author-settings' }
    data([mode: 'test'])
}
```

The first document is an `apps/v1` Deployment named `inventory`, with
`spec.replicas: 0`, `spec.paused: false`, and matching selector and Pod template
labels. The script's shared Pod closure authors two equivalent truststore
volumes and one credentials volume. The Deployment emits one truststore
with the gateway and worker mounts at their authored paths, plus the
credentials volume and worker mount. The second document is a `v1` ConfigMap
named `author-settings`, with
`data.mode` equal to the String `test`. The
[derive the identity of a Supplier Deployment and a maintained ConfigMap](application/src/inherited/test/example/app/TypedResourceIdentitySpec.groovy)
documentary test executes both scripts and asserts the complete documents.
Package qualification also checks deployment ownership and the pinned original
schemas, and rejects a duplicate rendered through the base Deployment.

The Package selects the Supplier and maintained roots from their defining
JARs. Each root supplies its exact public unkeyed factory. A specialization
inherits selected payload slots and must directly declare the same GVK,
scope and original-file digest as each annotated ancestor. An aliased or
inherited payload field claiming `apiVersion` or `kind` fails registration.
External names determine lexical wire order. Java field shadowing and duplicate
wire names also fail registration.

After publishing the Engine, Manifests, Supplier and Operator into the same
repository, prepare the example with Java 21:

```sh
application/gradlew -p application -Dmaven.repo.local=/absolute/repository \
  -PinheritedTarget test verifyPackageAssembly prepareSchelmIde
```

With the [ScHelm RenderScript GDSL](../../tooling/gradle-plugin/README.md#intellij-renderscript-completion)
active in IntelliJ, open the selected RenderScript and check completion for
`matchWorkload` inside `render(SupplierDeployment)` and `startAtZero` inside
`matchWorkload`. The automated qualification checks the generated GDSL,
statically compiled Groovy, Java calls and execution of the packaged script.
Native completion is a manual check.

For the [metadata-only release journey](../../docs/contracts/package-promotion.md),
`operator` accepts `-PoperatorPackageVersion=3.2.0-rc.1`; its thin JAR/version
remains `2.4.0`. After promotion to outer `3.2.0`, a newly built Application can
explicitly select `-PrequiredOperatorVersion=3.2.0` (the default), compiling
against that unchanged thin artifact. `-PpackageVersion=1.2.0-rc.1` independently
selects the Application candidate version. Promotion never changes the explicit
Operator requirement or workload image.
