# ScHelm Gradle Package plugin

`io.schelm.package` builds the ordinary compiled Application or Operator
ZIP from an explicitly selected Schema/renderer graph. Supplier libraries are
ordinary producer dependencies. It does not inspect a workload runtime classpath.
Java 21 and Gradle 9.7.1 are the current qualification baseline.

The [standalone Operator example](../../integration/external-producers/operator/build.gradle) combines
normal Groovy/Klum compilation, generated editor schemas, a thin JAR publication
and a complete Package. Copy its entire directory to a new location. Its Wrapper
and build use published plugin markers/artifacts, without `includeBuild`,
`withPluginClasspath`, checkout paths or `apply from`.

```groovy
plugins {
    id 'java'
    id 'io.schelm.package' version "${schelmEngineVersion}"
}
group = 'example'
schelmPackage {
    artifactId = 'platform-package'
    packageVersion = '3.2.0'
    descriptor = [kind: 'operator', id: 'platform',
        roots: [environment: [type: 'example.ops.Platform']]]
}
dependencies {
    bundled 'example:platform-schema:2.4.0'
    environmentOwner 'example:platform-schema:2.4.0'
}
```

Set `schelmEngineVersion` to the exact version of the finished Engine
publication, for example via `-PschelmEngineVersion=...`. For the target
example, set `schelmManifestsVersion` to the version of the selected Manifests
publication. Configure plugin and dependency repositories in `settings.gradle`.
For local qualification, pass the same `-Dmaven.repo.local=/absolute/repository`
to all producer and consumer Wrappers. The plugin marker group is
`io.schelm.package`; its implementation and tooling group is
`io.schelm`. No public release/Plugin Portal publication is implied.

`packageVersion` is mandatory and independent of `project.version`, Operator,
workload and image versions. Callers can supply a Provider from their own version
policy. The plugin has no Git-version algorithm or promotion lifecycle.
`artifactId` defaults to `<project-name>-package`; `groupId` defaults to its Maven group.
Thin and complete publications must have distinct Maven coordinates, so their
different POM contracts cannot overwrite each other.
`descriptor` supplies logical fields from the fixed typed `package.yaml`
contract; plugin-owned format/representation/runtime/version/JAR membership are
calculated. Scripts use `src/main/render` by convention; `schelmRender.sourceDirectory` can
select another authoring directory. The Package's `scripts.entries` and
`scripts.helpers` supply the authoritative compilation groups; Package producers
cannot independently override `schelmRender.entries/helpers`. A supplied
`renderDirectory` instead selects already prepared authoritative text and is also
the validation input.

## Render sources and Supplier libraries

Normal `src/main/groovy` remains compiled library/Schema code. Both plugins expose
`sourceSets.render.groovy` for IDE import, with compiled main, Schema, target and
helper dependencies on its compile classpath. Its ordinary joint Groovy compiler
task is disabled: `validateRenderScripts` compiles each entry separately together
with its declared helpers, matching the runtime's independent entry namespace.
This permits the same Adhoc class name in different entries. Helpers are compiled
together when a library declares only helpers. Undeclared `.groovy` text fails
validation rather than shipping unchecked.

A Supplier uses the same plugin artifact through a smaller plugin ID:

```groovy
plugins {
    id 'groovy'
    id 'maven-publish'
    id 'io.schelm.supplier' version "${schelmEngineVersion}"
}
schelmRender {
    entries = ['10-resources.render.groovy']
    helpers = ['SupplierRender.groovy']
    // sourceDirectory = layout.projectDirectory.dir('render-text')
    // supplierResourcePath = 'META-INF/schelm/supplier' // published resource prefix
}
```

Publish its ordinary Java component as usual. There is no Supplier Package
manifest, third runtime selection or complete-Package publication. Original text
is placed exactly once under `META-INF/schelm/supplier/` in that JAR; library
classes remain ordinary compiled classes. Validation classes stay exclusively in
`build/schelm/validation-classes` and are never added to JARs or ZIPs.

Applications can select unchanged text from one nontransitive Supplier JAR per
call, with paths relative to its resource prefix:

```groovy
configurations { supplierScripts { transitive = false; canBeConsumed = false } }
dependencies { supplierScripts 'example:supplier:1.0' }
schelmRender {
    fromSupplier(configurations.supplierScripts, 'SupplierRender.groovy')
}
```

Declare the imported helper in the Package's `scripts.helpers` as usual. Each
requested path selects one exact archive member, not an include pattern. Missing
or duplicate archive members fail with their JAR/resource path; duplicate selected
destinations (including collisions with local sources) also fail. Subdirectories
and original bytes are preserved. Wildcard characters are literal filename
characters, never selection patterns. Paths must be unambiguous relative `/`
paths; absolute paths, backslashes, empty segments and `.`/`..` segments fail.
The Supplier resource prefix is a lazy Property: it may be configured before or
after `fromSupplier`, and must match the producer's actual published prefix. `selectSupplierRender…`, `importSupplierRender` and
`prepareRenderSources` materialize only original bytes under `build/schelm/`;
the completed Package's `render/` remains authoritative. Keep the Supplier's
ordinary code dependency in the selected producer graph too.

Write the final execution sequence in the Application Package's `scripts.entries`.
It can interleave Supplier and Application entries, keeping each selected
recipe's documented dependencies in order. Filename prefixes, archive member
order and the order of `fromSupplier` calls have no effect on that sequence.
Select Application replacements before preparation, and import the Supplier
entries and helpers that the selected recipe actually uses. See the
[neutral Supplier example](../../libraries/reference-supplier/README.md).

Validation forks Java 21 with Groovy **5.1.3**, the actual `RenderScript` base and
producer libraries; it never uses Gradle's embedded Groovy or adds dependencies to
workload configurations. Extra validation-only libraries can be declared in
`renderCompiler`. It compiles without running entry bodies, constructing Models
or selecting an Environment. Groovy compilation catches syntax/import/class
failures; dynamic Binding, Builder and DSL property calls are not fully statically
checked. It does not replace rendering/output tests or establish complete IDE
assistance. Actual editor import/navigation acceptance remains separate.

Validation classes are disposable producer feedback, not supported executable or
testing artifacts. Do not put `build/schelm/validation-classes` or the render
SourceSet's class output on ordinary test classpaths. Renderer behavior tests
prepare and execute **original source** through the production
`GroovyScriptRenderer` / `ScriptPackageRenderer`, alongside normal compiled
library/Schema/helper dependencies. A test may reuse preparation for one unchanged
captured source/helper/context combination; each execution still uses fresh
Scripts and Bindings in independent entry namespaces. No production compilation
cache is introduced.

The external Supplier example locates original text through the existing render
source directory Property and tests the production compiler with isolated test
classpaths. The repository's integration renderer tests already consume original
text from complete Packages via `prepareProductRenderSources`, then invoke
`ScriptPackageRenderer`. Finished-Package qualification executes the actual
packaged `render/` text. Compile-only validation, source-based behavior tests and
packaged execution are separate checks.

`check`, `jar` and ordinary JAR publications depend on validation. Package ZIP
assembly and complete publication also depend on it. Inputs, output classes and
the Java launcher are declared; configuration-cache reuse and source invalidation
are exercised by the external producer gate. No remote build-cache guarantee is
claimed.

Declare `bundled`, `providedRuntime`, `providedOperator` and exact nontransitive
`applicationOwner`, `environmentOwner`, `environmentsOwner`, `overridesOwner`,
`rendererOwner` dependencies as applicable. The plugin subtracts
provided modules and rejects selected-version conflicts. It adds the current
host Runtime/renderer/backend requirements to its own `providedRuntime`
configuration. Their versions come from build-time plugin metadata, independently
of consumer Package/thin-JAR versions. It does not change `implementation`, `runtimeClasspath` or other
workload configurations. A combined thin-Schema/Package project explicitly adds
its own `jar` and extends `bundled` from its intended library graph, as the
example shows.

### Select target libraries

Target libraries configure the Script renderer. In the [external Application fixture](../../integration/external-producers/application),
the inherited-target mode selects the published Supplier and Kubernetes target
JARs. The latter provides maintained roots and the base Deployment class.

```groovy
dependencies {
    targetLibraries 'example.schelm:example-supplier:5.1.0'
    targetLibraries "io.schelm:schelm-manifests-kubernetes:${schelmManifestsVersion}"
}
```

With the finished engine, Manifests, Operator and Supplier publications in an
isolated Maven repository, run from that Application directory:

```sh
./gradlew -Dmaven.repo.local=/absolute/repository -PinheritedTarget \
    verifyPackageAssembly prepareSchelmIde
```

Use `targetLibraries project(':custom-targets')` for a project in the same build.
Set `schelmPackage { ownTargetLibrary = true }` to select the Application's
own `jar` task output. That setting adds the JAR to `bundled`. It can also serve
as the existing `applicationOwner`. Use the usual Gradle compile dependencies
where Application Schema code imports types from these libraries.

Each selected JAR contributes every class directly marked `@TargetResource`.
A selected JAR with no markers contributes zero roots. Bundled transitives
supply classes to the Package classloader and contribute roots only if also
selected. Gradle's bundled graph supplies the actual artifact after dependency
constraints and conflict resolution. The Producer reads bounded class metadata
from those exact original JARs without loading classes. The scan limits archive entries and expanded class bytes per JAR and across the selection. The same scan supplies
the deterministic descriptor declarations and the optional RenderScript GDSL.

The Runtime admits every declared root eagerly, including roots the Scripts
never use. Each root must pass the exact defining JAR, classloader, Klum Schema,
public unkeyed factory and resource scope checks. The outer descriptor is the
authoritative root selection. Other Producers can write those concrete
declarations directly. See the [Package contract](../../docs/contracts/package-distribution.md)
and [Script renderer contract](../../docs/contracts/script-package-renderer.md).

For an Operator whose `environmentOwner` is this project's own `jar`, the plugin
generates the existing `META-INF/schelm/package.properties` from the authoritative
`descriptor.id`, the actual compile-artifact version and `roots.environment.type`
inputs. The compile version comes from the matching thin publication or from the
project identity when unpublished; it is independent of `packageVersion`. Do not keep
a manually duplicated resource in that project; a duplicate fails resource
processing. Independently built Schema libraries keep their ordinary thin
descriptor. The producer checks provided Operator id and the Environment type's
presence in its exact declaring compile JAR; an Operator producer also checks a
present thin id/type against its outer Environment role. An Application declares
its exact required outer Operator Package version independently. Runtime pair
validation enforces that selection; the original compile identity remains in
producer evidence and the SBOM. [Promotion journey](../../docs/contracts/package-promotion.md)

Normal Klum `rootTypes`/`bodyRootTypes` select generation. Package roots without
an explicit `schemas` list derive their matching full/body resources from the
finished owning JAR; typed override roots work the same way. Exact filenames and
owner JARs are written to the final descriptor and validated there. The consumer
continues to export only explicit verified declarations without loading code or
searching private JARs. GDSL classifiers remain separate authoring publications.

For declared checkout data, add `inputs` to the descriptor with a same-named typed
LINK on the Application. Use an explicit selected bundled member as `jar`:

```groovy
inputs: [topicCatalog: [type: 'example.TopicCatalog',
    jar: 'lib/example-schema-1.0.jar', required: true]]
```

The existing Schema build generates `example.TopicCatalog.schema.json` and packages
it beneath `META-INF/schelm/json-schema/`. If `schemas` is omitted, the adapter
selects exactly that resource from the declared owner, without classloading or
private-resource discovery. An explicit list uses flat filenames, as root roles
do. Declaration/defining-JAR and claimed-resource validation use the normal
production preflight and assembly checks; no new Package role/configuration is
needed. The [typed input contract](../../docs/contracts/typed-checkout-inputs.md)
defines requiredness and consumption.

| Task | Result |
| --- | --- |
| `validateRenderScripts` | Independent compile-only entry/helper checks; outputs remain under `build/`. |
| `writeOperatorDescriptor` | Existing thin Operator metadata only when the selected owner JAR is produced here. |
| `writePackageInputs` | Adapter-local descriptor input and real Gradle resolution evidence. |
| `writePackageDescriptor` | Trusted typed writer emits `package.yaml`. |
| `writePackageSbom` | Existing CycloneDX tooling emits `metadata/sbom.cdx.json`. |
| `packageZip` / `assemble` | `build/distributions/<artifactId>-<packageVersion>.zip`. |
| `verifyPackageAssembly` / `check` | Shared `ProductArchive` preflight, original JAR/text comparisons, exact declared authoring resources, provided contracts, BOM consistency and independent repeat assembly. |
| `packageDependencyReport` | Optional standard Gradle report at `build/reports/package-dependencies.txt`. |
| `publish…` | Normal `completePackage` Maven publication, gated by verification, with no consumer dependency graph. |

Configure remote repositories using ordinary `publishing.repositories`. Thin
Java/Groovy publications coexist; their coordinates/versions stay independent.
`packageZip` alone assembles; use `check` or publication for qualification.
Configuration-cache compatibility and task up-to-date checks are distinct from
remote build-cache support, which these local evidence/tool tasks do not claim.

The Java plugin is a Gradle adapter. The existing Runtime owns descriptor and
finished-product policy; `package-sbom` owns CycloneDX generation and producer
comparisons. No second product validator or build-tool-neutral packaging engine
is introduced.

### IntelliJ RenderScript completion

#### Local RenderScript editor metadata

Opt in on the Package or Supplier project:

```groovy
schelmRender {
    ideGdsl = true
}
```

Run the project's Wrapper with Java 21 and the normal Package dependency repository:

```bash
./gradlew prepareSchelmIde
```

This task builds the project's main classes, materializes selected Supplier
sources, and runs `generateRenderGdsl` to refresh
`build/idea/schelm-render-gdsl`. Use it after `clean` so IDEA can resolve types
from the local Schema. Run `generateRenderGdsl` on its own when those classes
are already available and only the descriptor needs refreshing. Both tasks are
in the `schelm` group. Standalone KlumAST source mirrors, authored-Model GDSL
and JSON Schema generation use the tasks owned by the Schema or Model build.

For one command across opted-in projects, apply Takt's IDE plugin in the
consumer's root build:

```groovy
plugins {
    id 'com.blackbuild.takt.ide' version '0.1.1'
}
```

Resolve the plugin through the Gradle Plugin Portal. If your settings declare
`pluginManagement.repositories`, include `gradlePluginPortal()`. Run
`./gradlew :prepareIde` from the root. Each root or subproject with `schelmRender.ideGdsl = true` contributes
its own `prepareSchelmIde` task. Builds can use this lifecycle with their
existing version policy. The [published-plugin test](../../qualification/qualify-gradle-plugin.py)
runs the `takt-ide-opt-in` case against both kinds of producer and checks the
generated files.

Sync the Gradle project and reload from disk in IDEA. Open the generated
`schelm-render.gdsl` and activate it if IDEA offers the activation action.
The trial required manual activation. The descriptor root is registered through
the Gradle project's IDEA model. IDEA may show the root under `main`.

Open declared `*.render.groovy` entries in `render`, under the local authoring
root or `build/schelm/imported-render`. Check the Schema, Supplier and target
libraries in the `render` module's dependencies. IDEA imports those libraries
from the render Java compile task's classpath. ScHelm exposes the selected
bundled JARs as Gradle file locations on that classpath. Record the IDEA,
Groovy plugin and Java SDK versions with the results.

The descriptor uses the importing Application's `roots.application.type` and
`roots.environment.type`. The `environment` binding is one selected Environment.
The `roots.environments` and `roots.overrides` roles describe containers used to
construct and select that instance. With no Application `roots.environment`,
one provided Operator JAR that matches the declared Package identity and version
can supply the editor type. If the editor cannot resolve a concrete type, the
descriptor uses the base `Environment`. The binding names are virtual properties
contributed by GDSL. Go to Declaration on `model` or `environment` has no source
declaration to open. Use Go to Declaration on a completed member, such as a
property of the Application Model or Environment, to verify its type.

Check Basic Completion and declaration navigation for typed
`render(TargetClass) { … }` and `renderIf(condition, TargetClass) { … }` calls,
including a nested Builder call. Check
`render(Scope)` and one nested `TreeBuilder` operation separately. Compare the
typed result with the ScHelm descriptor disabled to see whether existing KlumAST
GDSL also contributes. For a scope control, put a same-suffix Groovy Script in
the scratch project's IDE content outside the configured render roots. An
undeclared Groovy file inside a render root is a validation error. If testing
that case in IDEA, remove the control before running `validateRenderScripts`.

Regenerate after moving the checkout or changing the entry selection or Package
context. Run `clean` and reimport to remove the generated root when opting out.
IDE completion and `validateRenderScripts` are separate checks. The validator
compiles original entries and helpers using the configured runtime base class.

## Opt-in author testing and published fixtures

Apply `io.schelm.author-testing` only in a project that wants the
qualified author-test convention. Supplier/Package plugins do not apply it.
It configures the ordinary `test` task with Spock 2.4-groovy-5.0 and a runtime
JUnit launcher. `schelmAuthorTesting.dslSourceSets` defaults to `test` and
`testFixtures` (when present): those sets receive Groovy 5.1.3 and KlumAST
runtime/annotations 4.3.0-m.5 plus the matching AST compiler on **compileOnly**.
Set the selection to `[]` when no test DSL classes are compiled. Explicit
per-role dependencies and native `spock` selections override defaults.
`schelmAuthorTesting.testSupport = true` optionally adds `schelm-test-support`;
no YAML parser or support artifact is added by default.


Defaults inspect declared dependencies in the applicable configuration and its
ancestors, using ordinary `Configuration.getAllDependencies()` without resolving
files or versions. Groovy, Klum runtime/annotations, Spock and optional support
use the selected implementation hierarchy (compile and runtime visibility).
The AST compiler uses only the selected compile-only hierarchy: a runtime-visible
compiler does not satisfy that role. The launcher checks the test runtime hierarchy,
including inherited implementation declarations, and is added only to runtime-only.
No parent or main configuration is mutated. Constraints and dependencies inside
transitive module/project graphs remain subject to normal Gradle resolution;
a constraint alone does not supply an artifact. Strict conflicts are preserved.

The two native bridge calls are public methods on the published KlumAST 4.3.0-m.5
`GroovyDependenciesExtension`: `skipSpock()` is its ordinary DSL opt-out, and
`getGroovyVersionDependency()` is the Provider used by its native dependency setup.
The qualified extension type is supplied by the native plugin implementation
artifact. Keep this small dynamic bridge against that public extension API rather than adding a dependency on the optional
native convention implementation/type to every author-testing plugin consumer.
It performs no method discovery or version selection. Native API changes require
qualification; this is no compatibility promise beyond the current baseline.

When a Supplier/Package plugin is present, tests receive the JVM property
`schelm.renderSources` from the lazy `schelmRender.sourceDirectory` Property.
The original directory is a declared input. No validation classes or render
source-set output is a test dependency. Move source text and configure that one
Property to relocate author tests without independent test path wiring.

Authors explicitly apply ordinary `java-test-fixtures` when needed and publish
the existing thin Java component with Maven Publish. Fixtures have no Package
role. Their classifier and normal Gradle variants follow the **thin library**
version, independently of outer Package/image versions. `testFixtures('group:library:version')`
consumes actual published classes/resources; `testFixtures(project(':library'))`
is normal project-local use. Both belong only on test configurations. This
convention adds no fixture registry, discovery, semantic Application or Environment.

The [author-testing journey](../../docs/adopter-journey/author-testing.md)
contains copyable setup, ownership, manual non-Gradle dependency selection,
prepared rendering and completed-Package boundaries. The independent
[external Application](../../integration/external-producers/author-tests) consumes Supplier and Operator
fixtures from Maven coordinates. `qualify-author-testing.py` exercises that
published boundary after the ordinary producer gate, with private Maven state,
source/resource invalidation, configuration-cache replay and runtime/product/BOM
isolation. Only the documented current Java 21/Groovy 5.1.3 lane is qualified;
upstream KlumAST #1110 owns the native Spock coordinate repair.

### Application preparation

An Application descriptor explicitly sets `preparation: [mode: 'trivial']`
or declares a joint preparer with `preparation: [mode: 'joint', type: 'example.DeploymentPreparer']`.
Select the joint preparer's exact bundled JAR through `preparationOwner`.
See [AppOp preparation and provisions](../../docs/contracts/script-package-renderer.md#appop-preparation-and-provisions).
