# Test a Supplier and its Application

Start with the behavior your Supplier promises, then widen the boundary only
when the question requires it. The [standard neutral Supplier](../../libraries/reference-supplier/README.md)
owns a small Application, concrete Environment, Kafka projection and original
render text. Its [executable author tests](../../libraries/reference-supplier/src/test/groovy/io/schelm/supplier)
are ordinary Spock specifications using production APIs and the optional
[test-scope support artifact](../../modules/test-support/README.md).

## Choose the smallest useful boundary

| Level | Owner and question | Executable reference |
| --- | --- | --- |
| Schema/Model | Supplier or Application: do construction, defaults, constraints and links mean what we promise? | `SchemaSpec`, `ModelFilesSpec` |
| Plain projection | Projection author: do names, physical resources and ACLs relate correctly without modifying the input? | `ProjectionSpec` |
| In-process rendering | Render author: does our shipped text construct the expected targets and complete checked artifacts? | `RenderSpec` |
| Independent completed Package/CLI | Application/Operator producer and ScHelm: do real archives, selected roots/loaders, lock, CLI and publication work together? | [SupplierPackageJourneySpec](../../modules/cli/src/test/groovy/io/schelm/cli/SupplierPackageJourneySpec.groovy), [qualification](../agents/validation.md) |
| Optional equivalence/deployment | Application and Operations: does this reproduce the chosen Helm/golden contract or behave on the selected platform? | [comparison journey](README.md#5-compare-the-manifests) |

A fast render test cannot establish archive ownership, dependency completeness,
resolver/lock admission, CLI isolation or filesystem publication. Retain those
independent integration checks. Compile-only `validateRenderScripts` proves
compilation of selected source, not behavior; its output is never the behavior
test classpath.

## Run the neutral example

Run these commands from the repository root with Java 21. On macOS:

```sh
export JAVA_HOME="$(/usr/libexec/java_home -v 21)"
export SCHELM_TEST_REPO=/absolute/assignment-owned-maven-repository
```

Use one repository for all prerequisite producers and consumers. Starting from
no Schelm publications, publish in this order (normal Gradle caches are fine):

```sh
manifests=/absolute/schelm-manifests
export ORG_GRADLE_PROJECT_schelmEngineVersion="$(./gradlew -q :printVersion)"
export ORG_GRADLE_PROJECT_schelmManifestsVersion="$("$manifests/gradlew" -p "$manifests" -q :printVersion)"
./gradlew -Dmaven.repo.local="$SCHELM_TEST_REPO" publishToMavenLocal
"$manifests/gradlew" -p "$manifests" -Dmaven.repo.local="$SCHELM_TEST_REPO" \
  "-PschelmQualificationEngineVersion=$ORG_GRADLE_PROJECT_schelmEngineVersion" \
  publishToMavenLocal
```

Then the smallest Schema feedback command is:

```sh
bash libraries/reference-supplier/gradlew \
  -p libraries/reference-supplier \
  -Dmaven.repo.local="$SCHELM_TEST_REPO" test --tests '*SchemaSpec'
```

Replace the filter with `*ProjectionSpec`, `*ModelFilesSpec`, `*CatalogAdapterSpec`
or `*RenderSpec` for that boundary. Run `test` without a filter for all author
cases, or `check` to include source validation. The separate standard Application build assembles the two Package ZIPs. The existing authoritative runner already invokes this build's
`clean check publishToMavenLocal`, so the cases execute in CI without a new hook.
Prerequisite publication alone is setup, not prerequisite qualification.

For integration from a clean source checkout, use the
[full runner](../agents/validation.md), including
its Python, kubeconform and pinned Keycloak prerequisites. It builds all remaining
producers, independent GitOps fixtures and the packaged CLI before executing
Supplier journeys. A raw CLI `test --tests '*SupplierPackageJourneySpec'` needs
those prepared products/fixtures; it is not a standalone first-build command.
These fast tests have no cluster, Helm or fixed-duration acceptance requirement.

## Use the real compiler and test dependencies

The [example build](../../libraries/reference-supplier/build.gradle)
uses Java 21, Groovy 5.1.3, public KlumAST 4.3.0-rc.2 and Spock 2.4-groovy-5.0.
Its native Groovy convention and `com.blackbuild.klum-ast-schema` set up main
Schema compilation. Set `schelmEngineVersion` and `schelmManifestsVersion`
to the exact finished publications used by the build. Enable author testing
explicitly:

```groovy
plugins {
    id 'com.blackbuild.convention.groovy' version '4.3.0-rc.2'
    id 'com.blackbuild.klum-ast-schema' version '4.3.0-rc.2'
    id 'io.schelm.supplier' version "${schelmEngineVersion}"
    id 'io.schelm.author-testing' version "${schelmEngineVersion}"
    id 'java-test-fixtures' // only when this library intentionally exports fixtures
    id 'maven-publish'
}
groovyDependencies { groovyVersion = '5.1.3' }
java { toolchain { languageVersion = JavaLanguageVersion.of(21) } }
schelmAuthorTesting {
    testSupport = true // optional source-aware Model/render/YAML mechanics
    // dslSourceSets = ['test'] // omit DSL compiler roles from ordinary fixtures
}
dependencies {
    // Author-owned target selection, not a universal fixture or target catalog.
    testImplementation "io.schelm:schelm-manifests-kubernetes:${schelmManifestsVersion}"
}
```

The author-testing plugin selects the qualified Spock `2.4-groovy-5.0` default
and JUnit Platform launcher for the ordinary `test` task. It supplies matching
KlumAST runtime/annotations and a **compile-only** AST compiler to selected
`test`/`testFixtures` source sets (both by default, only when present). It does
not apply `java-test-fixtures`, publish a component, add dependencies to main,
or select an Environment. Set `dslSourceSets = []` for tests without DSL classes.
The optional support artifact supplies its safe YAML parser; it is absent by
default. Target catalogs and semantic assertions remain authored test code.

Native KlumAST 4.3.0-rc.2 configures main Schema compilation and maps Groovy 5.1
to the published Spock `groovy-5.0` family. The opt-in plugin owns the additional
fixture compiler roles and per-role defaults. It uses native `skipSpock()` so
its explicit/inherited test dependency policy remains authoritative, with a
fixed published `groovy-5.0` default; it adds no version selector.
Direct and inherited declarations in the appropriate test configuration hierarchy
suppress the corresponding defaults. Groovy, Klum runtime/annotations, Spock and
support must be compile-and-runtime visible; a compiler must be declared in the
compile-only hierarchy. The launcher may come through either runtime-only or
implementation ancestry. Runtime-only compiler declarations do not satisfy the
compile-only role. Transitive module/project dependencies are not inspected to
invent overrides, and constraints retain ordinary Gradle version semantics.
[KlumAST #1110](https://github.com/klum-dsl/klum-ast/issues/1110) records the native
Groovy 5.1 family mapping included in this RC. There is no new lane or cross-Groovy binary fixture promise. The
[plugin contract](../../tooling/gradle-plugin/README.md#opt-in-author-testing-and-published-fixtures)
records the two public native API methods used by the small dynamic bridge and
why it avoids a mandatory native implementation dependency.

Behavior tests read `System.getProperty('schelm.renderSources')`. A declared JVM
argument provider derives it lazily from `schelmRender.sourceDirectory`, also
tracking the directory as a Gradle input. Move the files and change only that
Property to relocate tests and producer validation together. No validation or
render-source-set classes are added to behavior classpaths. Caller-owned
`ScriptRenderTest.prepare(...)` still captures original text; each execution
uses fresh Scripts/Bindings and independent entry namespaces.

Restricted plugin repositories must admit the `io.schelm.author-testing`
marker group alongside the existing Supplier/Package markers and the implementation
group `io.schelm`. The [working settings](../../libraries/reference-supplier/settings.gradle)
show the full filter. `-Dmaven.repo.local` selects the isolated repository.

Without this Gradle convention, select the same dependencies explicitly: Groovy
5.1.3, KlumAST runtime/annotations 4.3.0-rc.2, `klum-ast:4.3.0-rc.2` only on the compilation
classpath for each DSL-bearing test/fixture source set, Spock
`2.4-groovy-5.0`, and a matching JUnit Platform launcher on test runtime. Add
`schelm-test-support` at the Engine version only when its helpers are used, plus the
actual target/backend libraries selected by the tests. Keep original render text
as a tracked test input. No Maven plugin or build-tool abstraction is required.

## Share intrinsic validation through an interface

Kafka topic provisioning has the same local rules in Order, Worker and
Supplier Schemas. A managed topic needs a literal pattern and a partition
count. A prefix selects external topics and cannot declare a partition count.
The Engine API publishes these rules with the
[`KafkaTopicProvisioning` interface](../../modules/api/src/main/groovy/io/schelm/api/KafkaTopicProvisioning.groovy).

```groovy
interface KafkaTopicProvisioning {
    KafkaTopicManagement getManagement()
    KafkaTopicPattern getPattern()
    Integer getPartitions()

    @Validate
    public static class Rules {
        private final KafkaTopicProvisioning topic

        public Rules(KafkaTopicProvisioning topic) {
            this.topic = topic
        }

        public void provisioningContract() {
            assert topic.management != KafkaTopicManagement.MANAGED || topic.pattern == KafkaTopicPattern.LITERAL :
                'managed Kafka topics require LITERAL pattern; PREFIX selectors must be EXTERNAL'
            assert topic.management != KafkaTopicManagement.MANAGED || topic.partitions != null :
                'managed Kafka topics require partitions'
            assert topic.pattern != KafkaTopicPattern.PREFIX || topic.partitions == null :
                'PREFIX selectors cannot declare partitions'
        }
    }
}
```

With KlumAST 4.3.0-rc.2, declare the public static `@Validate` class directly
inside the interface. Give it exactly one explicit public constructor that
takes that interface type. Declare each rule as a public parameterless instance
method. The getters supply Model values. KlumAST invokes the nested rule on the
completed Model and runs a declaration once even when several inheritance paths
reach it. The same lifecycle works when a Schema compiles against the published
interface JAR. [KlumAST interface validation](https://github.com/klum-dsl/klum-ast/blob/v4.3.0-rc.2/docs/user/Validation.md#validation-classes-in-interfaces)

The [`KafkaTopic` Schema](../../modules/api/src/main/groovy/io/schelm/api/Kafka.groovy)
implements the interface through its Model properties. Its `@DSL` subtypes
inherit the rule. This excerpt shows the properties used by the interface.

```groovy
@DSL
abstract class KafkaTopic implements KafkaTopicProvisioning {
    @Required
    KafkaTopicManagement management = KafkaTopicManagement.MANAGED

    @Required
    KafkaTopicPattern pattern = KafkaTopicPattern.LITERAL

    @Min(value = 1L, message = 'partitions must be positive')
    Integer partitions
}
```

Order uses `WriteOnlyTopic`, and Worker uses `ReadOnlyTopic`. These same types
can complete independently of an Environment.

```groovy
def writer = WriteOnlyTopic.Create.FromStruct([partitions: 2])
assert writer.management == KafkaTopicManagement.MANAGED
assert writer.pattern == KafkaTopicPattern.LITERAL
assert writer.partitions == 2

def reader = ReadOnlyTopic.Create.FromStruct([management: 'EXTERNAL', pattern: 'PREFIX'])
assert reader.management == KafkaTopicManagement.EXTERNAL
assert reader.pattern == KafkaTopicPattern.PREFIX
assert reader.partitions == null

// Fails with a KlumValidationException because the default management is MANAGED.
ReadOnlyTopic.Create.FromStruct([pattern: 'PREFIX'])
```

The last call reports `managed Kafka topics require LITERAL pattern; PREFIX
selectors must be EXTERNAL` at error severity. The executable example is
[`KafkaTopicContractSpec`, “a managed writer and an external prefix reader share the provisioning rule”](../../modules/api/src/test/groovy/io/schelm/api/KafkaTopicContractSpec.groovy).
The neighboring test uses construction with automatic `VERIFY` deferred to
inspect the stored finding and its `Rules.provisioningContract()` origin before
explicitly verifying the same Model.

Order's supported partition ranges still belong to the Order Schema, and
fixed access directions belong to the Kafka topic types. Joint Preparation checks require
both the completed Application and the completed Environment, for example when
checking whether two declarations resolve to the same physical topic after
binding Kafka Facts. The ScHelm Canvas has its own lifecycle. Keep those
joint checks in preparation after binding.

## Construct Models before reaching for files

[AuthorModels](../../libraries/reference-supplier/src/testFixtures/groovy/io/schelm/supplier/AuthorModels.groovy)
constructs `SupplierEnvironment.Create.With('test')` directly. A provider file
is not compulsory for unit tests. The ordinary Application Builder receives the
selected completed Environment as a LINK. `SchemaSpec` also calls `Create.FromStruct`
with a Map and a construction closure supplying that same Environment.
Both preserve the selected instance and its Facts/naming strategy identity.
Owned children use generated relationship methods; borrowed sources use LINK.
After projection/rendering, assert identities and values again. Completed Models
reject property writes; their immutability does not isolate arbitrary mutable
objects passed separately in a Script Binding.

When file selection/parsing is the subject, use real files.
[ModelFilesSpec](../../libraries/reference-supplier/src/test/groovy/io/schelm/supplier/ModelFilesSpec.groovy)
loads UTF-8 YAML and Groovy through `ModelFileLoader`, selects `environments.test`,
and loads the Application with explicit selected context. It checks duplicate-key
rejection and attempts to replace the reserved Environment. Temporary files have
Spock's scoped lifecycle. File YAML loading derives a keyed root's key from its filename, so choose intentional filenames.
For YAML text and Maps, `ModelFileLoader.loadYaml(schema, text, sourceName, key, context)`
and `fromMap(schema, input, sourceName, key, context)` share that same production
construction lifecycle and decoder. Pass an explicit key for a keyed Schema and
null for an unkeyed Schema. Both accept the existing final construction override
closure; LINK context is seeded before authored commands and cannot be replaced
by input. Source names are opaque diagnostic identities.

[ModelFixturesSpec](../../libraries/reference-supplier/src/test/groovy/io/schelm/supplier/ModelFixturesSpec.groovy)
uses `ModelFixtures.yamlResource(schema, callerLoader, resourceName, key, context)`
for scoped strict UTF-8 resource loading without a temporary file, then compares the
supported File/text/Map routes and exact selected Environment identity. It selects
`environments.test` explicitly; the helper supplies no universal fixture or
Environment selection policy. Groovy input remains the production File route.

### Absence, null, empty, false and zero

Use the actual route's behavior rather than a Groovy-truth default assumption.
The neutral cases establish:

| Input | Current example behavior |
| --- | --- |
| Omitted `optionalOutput` | No optional child or contribution |
| `optionalOutput: {}` | Child exists; primitive `enabled` defaults to false |
| Disabled child, missing/empty value | Valid; no optional contribution |
| Enabled child, null/empty/blank value | Render fails the authored integration rule; no successful partial snapshot |
| Omitted `config` or `config: {}` | Empty Map before the renderer adds its two derived entries |
| Direct Builder `value: null` on the optional child | Nullable scalar remains null; not an enabled-valid value |
| Explicit `false` / String `'false'` | Boolean decision / String config value respectively; no truth-based replacement |
| Integer zero | Valid in `JvmRuntimePolicy.initialRamPercentage`; invalid Topic partitions with authored `partitions must be positive` fact |

Explicit structured null for an owned child is not equivalent to omitting it on
the original public 4.2.1 baseline: the observed `optionalOutput: null` route rejects the expected domain
Map. The same observation probe rejected structured `config: null` and explicit
null child scalars (`enabled` and `value`), unlike the direct Builder scalar route.
These observations are not permanent defect assertions. Do not promise general
null/empty equivalence across Builder, structured
input and copy/overlay routes, and do not freeze upstream limitations as permanent
regression expectations. Empty containers can be intentional values. Add cases
at your actual construction boundary when your Schema makes that distinction.

`SchemaSpec` uses exact `EXTERNAL`/`PREFIX`/`READ` input tokens; lowercase
`external` fails conversion. Render assertions separately require exact emitted
`Write`/`Describe`, `literal` and `scram-sha-512` tokens.

### Adapt a generated catalog while a Builder is active

[CatalogAdapterSpec](../../libraries/reference-supplier/src/test/groovy/io/schelm/supplier/CatalogAdapterSpec.groovy)
is a bounded typed counterexample to requiring `Object`/`CompileDynamic` everywhere.
The public interface is `NeutralKafka_DSL.Builder`; its generated
`deadLetter(Map, Closure)` returns `WriteOnlyTopic_DSL.Builder`, a child Builder
view rather than a completed `WriteOnlyTopic`. The test compiles a static adapter,
checks that signature and invokes it from an `@AutoCreate` hook using the ordinary
`messaging { ... }` and `deadLetter(...)` relationships in one root lifecycle.

Inside the hook, the catalog relationship is also a Builder view. The example
projects its record partition counts into `List<Integer>` for the adapter instead
of pretending that view is a completed catalog Model. It neither accesses internal
Models nor completes a nested root or copies the whole graph. This verifies this
small signature/adapter shape, not every catalog topology or IDE inference.
The input generator emits `{records: [...]}` around its list-shaped catalog;
Operations does not manually repair generated files. Full checkout declaration,
decoding and LINK admission remain the [typed input contract](../contracts/typed-checkout-inputs.md).

## Assert the complete rendered structure

[RenderFixture](../../libraries/reference-supplier/src/test/groovy/io/schelm/supplier/RenderFixture.groovy)
now contains only Supplier-owned target selections, source entries/helpers, metadata,
namespace and explicit postprocessor choices. With `ScriptRenderTest`, map each
selected target Class to its exact defining JAR. Targets may come from multiple
JARs. The fixture checks each target's artifact and loader identity, registers its
public unkeyed factory, captures the original entries and helpers through the
planner, and executes the production renderer, finalizer and required duplicate
check. The fixture selects no Operations or Schelm ownership postprocessors.
Completed Package ownership and admission are checked separately.
Application Package tests should use their real descriptor's
declarations through `ScriptPackageRenderer`, rather than repeating the target list
in a Supplier catalog.

The returned `ArtifactSnapshot` retains every real artifact and raw YAML.
`YamlDocuments.artifact(snapshot, exactPath)` rejects missing/ambiguous artifacts
and checks the YAML media type; `documents(artifact)` independently checks that media type and parses the entire YAML stream
with safe duplicate-key rejection. `resource(documents, apiVersion, kind, name, namespace)`
requires exactly one match. These are structural Maps, not reconstructed target
Schemas or per-kind assertions. The author still asserts all intended artifact
paths, document order, complete data, scalar types, Topic spec, labels and exact
User ACL relationships. A string containing `\n---\n` remains one scalar.

`RenderSpec` retains missing/ambiguous selector controls separately from a new
production rejection example: it edits the second original entry to emit another
ConfigMap named `neutral-runtime`, after a positive control renders the normal
three documents. Real registration, backend rendering, bundling and finalization
produce `ArtifactChecks.CheckFailure` with a public `DUPLICATE_RESOURCE` violation,
both document locations and real origins. No partial snapshot is returned.

Caller-owned `ScriptRenderTest.PreparedRender` reuse is explicit and scoped to
unchanged captured source, helpers, classpath and context. This immutable handle
retains the production `PreparedPlan` and corresponding target-owned check scopes
privately. Execute with `prepared.render(bindings, bundlePath, defaultNamespace,
operations, schelm)`: there is no API accepting an arbitrary plan on a different
catalog. A focused regression exercises the handle successfully and rejects an
attempt to execute it through an unrelated catalog. An original helper edit changes fresh
preparation while an existing prepared plan retains captured bytes. Another test
uses the same class name in both entries, mutates each entry's Binding and increments
an instance field; repeated executions require fresh Scripts/Bindings and independent
entry compilation. Validation-only classes remain absent from behavior classpaths.

The original 75-line `RenderFixture` becomes a 26-line author fixture (including
imports/comments/blank lines), plus a 4-line author-side artifact contract wrapper
in `RenderSpec`. The shared artifact contains the extracted registration/execution/
YAML mechanics and additional guards. This reduces per-author setup; total repository
code grows because the reusable artifact and regression controls are new. Model
File tests remain when files are the subject, and author Models/projections/policy
are not moved into shared support. This is no measured runtime saving.

This Supplier currently owns no Deployment or configHash policy. It has no hash
assertion and must not depend on a concrete Application just to obtain one.
If your Application owns configHash, test that intended ConfigMap-data changes
alter it and unrelated changes do not, through that Application's real renderer.
Keep the selected fields and hash policy explicit; do not add hashing to ScHelm
or normalize away a differing checksum merely for an equivalence comparison.

## Assert failures using the facts available today

For validation, assert `KlumValidationException.validationResults`, each result's
public `issues`, and relevant `member`, authored `message` and `level` facts.
`SchemaSpec` checks the partitions member and authored Bean Validation message.
For conversion use the actual `KlumModelException` and narrowly relevant diagnostic
text when there is no structured converter fact. For rendering, `RenderExecutionException`
exposes phase, selected source and original cause; `RenderSpec` checks those plus
the authored single-line integration rule. Never pin a whole formatted multiline
message or parse breadcrumbs into an invented JSON pointer.

KlumAST 4.3.0-m.1 adds partial stored result context and core issue origins
under [#1151](https://github.com/klum-dsl/klum-ast/issues/1151). Context can be
unavailable; Bean constraint origins (V3/V4) and construction/converter paths
under [#1152](https://github.com/klum-dsl/klum-ast/issues/1152) remain undelivered.
SPI producers must call `addIssue` with a fresh issue per result; `issues` is read-only. See the [current diagnostics boundary](../contracts/typed-checkout-inputs.md#authoring-diagnostics-and-reproducibility).
Do not hide the real exception/cause behind a universal `assertInvalid.at(...)` API.

## Reuse fixtures without inventing a framework

The Supplier owns a fixture Application exercising its semantic contract;
Operations owns representative sample Environments/platform Facts. One fixture
Application cannot stand in for all Suppliers. `AuthorModels` now lives in
`src/testFixtures` beside the Supplier's UTF-8 `author/*.yaml` resources. It
constructs fresh completed Models with explicit selected context; it supplies no
Environment discovery policy. The existing projection-Schema fixture is published
in the same ordinary test-only variant.

Apply ordinary `java-test-fixtures` and publish the thin Java component using
Maven Publish (the native Klum Schema plugin already creates `mavenJava`). Gradle
publishes its fixture classifier and `.module` API/runtime variants beside the
thin library. An independent Application test build consumes them by coordinate:

```groovy
dependencies {
    api "io.schelm:schelm-reference-supplier:${schelmEngineVersion}"
    testImplementation(testFixtures("io.schelm:schelm-reference-supplier:${schelmEngineVersion}"))
    testImplementation(testFixtures('example.schelm:example-operator:2.4.0'))
}
```

The [external Application example](../../integration/external-producers/author-tests)
extends the real Supplier Schema, consumes both fixture classes and classpath
resources through `ModelFixtures`, and selects the Environment explicitly. The
Operator owns `OperatorFixtures`; its fixture version is the thin `2.4.0`,
independent of outer Package `3.2.0`. Gradle project-local use is the ordinary
`testImplementation(testFixtures(project(':supplier')))`, with the same scope.
A non-Gradle consumer must explicitly select the `test-fixtures` classifier at
the **thin library version**, the thin library itself and all fixture runtime
requirements: Maven POMs cannot express Gradle's fixture variant selection.
Read the published Gradle module metadata/producer dependency declaration rather
than assuming that the classifier alone brings the correct fixture graph.

Keep all fixture dependencies outside `bundled`, main runtime, completed Package
JARs and SBOM membership. The [focused published-fixture gate](../../qualification/qualify-author-testing.py)
uses independent builds with actual Maven publications, no project substitution,
and one Java 21/Groovy 5.1.3/KlumAST 4.3.0-rc.2/Spock 2.4-groovy-5.0 lane. It covers
source relocation, configuration-cache replay, original-source and published-resource
invalidation, missing/conflicting fixture/compiler inputs, actual runtime graphs
and finished Application/Operator products. It reuses prepared prerequisites;
negative cases do not repeat the baseline build. Run it after prerequisite and
fixture publication, with the external producer directory from the normal plugin
gate as the third argument. Full qualification invokes both gates in order.

Share completed immutable fixtures and caller-owned classpath setup when their
contract permits it. The planner's prepared capture may be reused for repeated
runs against that same source/classpath context. Keep each entry's Script and
Binding namespace fresh; the production executor already does this, with
[per-entry/run regression coverage](../../modules/runtime/src/test/groovy/io/schelm/renderscript/GroovyScriptRendererSpec.groovy). Use ordinary
`Template.With` scoped callbacks when context templates are required, as
`ModelFileLoader` does, so cleanup occurs even on failure. Do not introduce global
Script/Binding caches or a performance framework. Any cold/warm timing must state
cache state, preparation scope and executed commands.

## Widen deliberately

Exact YAML bytes/presentation are appropriate when formatting itself is a contract
or at an explicit golden/CLI regression boundary. Keep semantic unit assertions
structural; do not erase scalar types, list order or missing documents to pass.
Golden updates require review and must never happen automatically during tests.
For Helm comparison retain the complete input context, compare all resource
identities, and explain each intentional difference as in the
[comparison journey](README.md#5-compare-the-manifests). Cluster deployment and
optional manifest-policy validation remain separate from these tests.
