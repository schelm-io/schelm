# Independent projection check

Run with a Java 21 JDK, Python 3 and the Engine and fixture Gradle
dependencies already cached, including Guice and Jakarta Inject. Pass a new absolute results directory.

```sh
bash integration/projection/verify.sh /absolute/new-results
```

The check publishes the Engine projection runtime and compiler, then builds
and publishes a child projection using only those finished publications.
A separate build compiles the consumer against the published child and
runs the consumer JAR in a fresh JVM with the runtime artifacts. The runner
checks dependency metadata, archive contents, KlumWrap notices and expected
compiler diagnostics at their original source positions. It leaves logs and
the isolated Maven repository in the results directory.

The Playground sources compare provisional authoring forms with handwritten
code. They live in the consumer fixture and are exercised by
`verifyPlayground`. Use the same isolated repository as the finished
publication check to run this comparison on its own.

```sh
./gradlew --offline -p integration/projection/consumer \
    -Dmaven.repo.local=/absolute/results/maven -PschelmEngineVersion="$selected_engine_version" verifyPlayground
```

The separate `verifyBindingPlayground` source set uses the finished Engine API
and Runtime alongside the generic projection artifacts. It compares two
Supplier entries with a real KlumAST-created Model, the ScHelm declaration
catalog, and a downstream Application entry. The generic consumer JVM retains
its projection-only dependency graph.

Normal qualification calls the consumer phase immediately after publishing the
Engine. To replay only that phase, supply the existing isolated Maven
repository and a new evidence directory. Pass the same Gradle flags as the
parent build, including `--offline` when appropriate. Use the exact
`selected_engine_version` from the receipt for the finished publications.

```sh
ORG_GRADLE_PROJECT_schelmEngineVersion="$selected_engine_version" \
    bash integration/projection/verify.sh --published /absolute/maven-repository /absolute/new-results --offline
```

## Canvas authoring

`@Canvas` generates an ordinary typed JVM constructor from the declared
`@Donor` fields. On each output, `@From` selects, navigates or filters.
`@Project` transforms that result or constructs a marked child.
`@Wrap` generates live delegated accessors along a donor property path.
With `@From` alone, the output holds the exact result, including a borrowed
object or container. These are authoring conventions for ordinary Groovy
expressions. Selectors remain donor-scoped.

A field annotation can imply the donor role by carrying `@Donor` directly
or through other annotations. Use runtime retention on the intermediate
annotations when publishing a reusable composition. A field supplies one
constructor argument even when several paths reach `@Donor`. A cycle that
can reach `@Donor`, a static donor, or a donor combined with `@From`,
`@Project`, `@Wrap`, or `@Role` is a compile error. Composed annotations
define donor fields within `@Canvas`.

The generated `@CanvasConstructor` keeps declaration order and the exact
field types. A direct `@Donor` is visible on the emitted field at runtime.
To expose runtime metadata on a constructor parameter, mark the field
annotation with `@CopyToDonorParameter` and give it runtime retention and
a target that permits parameters. Canvas copies the annotation applied to
the field with its authored values. Annotations in the composition chain
do not propagate to the parameter.

`@Canvas(from = { donor })` opts into same-name selection for declared
instance properties and explicit private `@Wrap` markers. The operand
must name one declared donor. An explicit `@From` overrides it. Donors,
contributed slots, static members and other implementation fields are
outside the convention. Missing donor properties are compilation errors.
`@Role` defaults to `DERIVED` for explicitly annotated fields. An explicitly
derived field needs a source, while an unannotated property without a
default or explicit mapping keeps ordinary Groovy semantics.

`@Role(UNMANAGED)` leaves the field under ordinary Groovy authoring, even
with a default donor. The field can be mutable, final or initialized.
`@Role(CONTRIBUTED)` reserves a final field for the private, constructor-only
`@Contribute` method. That method assigns each contributed field once after
the derived fields and may read initialized slots or typed local values.
Neither role combines with `@From`, `@Project` or `@Wrap`, and donor
declarations have their own role outside this annotation.

With a collection source, implicit `it` is the List element or Map value.
A typed parameter can designate an element, Map entry or whole container.
Two typed parameters designate the original Map key and value. The
compiler requires a unique match using the selected source's Groovy type.
The earlier `wholeCollection` switch is gone. Map element operations keep
the exact keys and encounter order. Element operations own unmodifiable
List or Map membership. A whole-container operation returns its exact
result, with its own type, identity and mutability. Contextual marked-child
construction still uses `@Project(with = { [...] })` without an operation
closure.

A Canvas may use an ordinary superclass that permits the generated
constructor. Canvas-to-Canvas inheritance is deferred. Its design needs
inherited and additional donors, JVM constructor chaining, default donor
inheritance and overrides, inherited projections and Wrap behavior,
field ownership and overriding, hooks across class boundaries, and a
separate binary superclass constructor-metadata check.

### IntelliJ Canvas constructor parameters

Generate an IntelliJ descriptor for selected Canvas classes when you want
parameter information in source-authored Groovy. For a Canvas with two donors,
the positional call and its result look like this:

```groovy
package example

import io.schelm.projection.*

@Canvas
class WorkloadView {
    @Donor ApplicationInput model
    @EnvironmentDonor EnvironmentInput environment
    @From({ model.name }) String name
}

// With model.name == 'orders' and a non-null environment:
assert new WorkloadView(model, environment).name == 'orders'
```

Here `@EnvironmentDonor` is a runtime-retained field annotation composed from
`@Donor`. The contributed constructor is
`WorkloadView(ApplicationInput model, EnvironmentInput environment)`.
[The WorkloadView documentary test](../../modules/projection-compiler/src/test/groovy/io/schelm/projection/compiler/CanvasGdslSpec.groovy)
checks both the construction result and the generated descriptor.

GDSL generation supports top-level and static nested Canvas classes with
concrete donor types, including types such as `List<EnvironmentInput>`.
If a selected Canvas is a non-static inner class or a donor type references a
type variable, the generator reports the class and the offending shape.
These Canvas classes compile and can be called normally.

To opt in, add this to the Groovy project that already compiles the Canvas
against `schelm-projection-compiler`. List the binary names of the Canvas
classes to include. For a static nested class, use a literal `$` in its binary name.

```groovy
apply plugin: 'idea'

def canvasGdslDir = layout.buildDirectory.dir('idea/schelm-canvas-gdsl')
def canvasGdsl = canvasGdslDir.map { it.file('schelm-canvas.gdsl') }

tasks.named('compileGroovy') {
    groovyOptions.parameters = true
}

tasks.register('generateCanvasGdsl', JavaExec) {
    classpath = sourceSets.main.output + sourceSets.main.compileClasspath
    mainClass = 'io.schelm.projection.compiler.GenerateCanvasGdsl'
    args canvasGdsl.get().asFile, 'example.WorkloadView'
    outputs.file(canvasGdsl)
}

idea.module {
    resourceDirs += canvasGdslDir.get().asFile
    generatedSourceDirs += canvasGdslDir.get().asFile
}
```

Run `./gradlew generateCanvasGdsl` with Java 21, sync the Gradle project in
IntelliJ, and open the generated `schelm-canvas.gdsl`. Use **Activate**
if the editor offers it. For a Groovy call to `new WorkloadView(...)`, invoke
**Parameter Info** inside the parentheses. Run the same task after changing
donor declarations or the selected class list. It replaces the descriptor.
To disable generation, remove the opt-in block, delete
`build/idea/schelm-canvas-gdsl/schelm-canvas.gdsl` (or run `clean`), and sync
the project again.

The task reads the marked constructor from the compiled classes on its
classpath. Groovy's `parameters` option retains the authored names there.
Generation does not initialize the Canvas or donors. The descriptor lives
under the build directory and is an IDEA resource root only.

### Required donors

Every reference donor must be non-null, including donors declared through
composed annotations and donors that no selector reads. The constructor
checks its donor arguments in declaration order before running any derived
selector, nested projection or contribution hook.

```groovy
package example

@Canvas
class DeliveryView {
    @Donor DeliveryInput input
    @Donor String region
    // Derived and contributed fields omitted.
}

new DeliveryView(input, 'west')  // Keeps the original donor references
new DeliveryView(input, null)    // IllegalArgumentException
```

With a valid `input`, the second call throws an `IllegalArgumentException`
with the message
`Canvas example.DeliveryView requires non-null donor 'region'`.
See [CanvasCompilerSpec](../../modules/projection-compiler/src/test/groovy/io/schelm/projection/compiler/CanvasCompilerSpec.groovy)
for the scenario “a later null donor is rejected before projection work even
when unused”.

### Constructor annotations

Use `@ConstructorAnnotations([Audited])` alongside a direct `@Canvas` to
add constructor declaration metadata. A convention annotation can carry the
same request and other conventions can compose it. Use runtime retention on
convention annotations so their metadata is available across separate
compilations. A direct `@Canvas` activates the local Groovy transform.
The transform then reads constructor metadata from that class and its
conventions.

```groovy
import groovy.transform.CompileStatic
import io.schelm.projection.*
import java.lang.annotation.*

@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.CONSTRUCTOR)
@interface Audited {
    String category() default 'ledger'
}

@ConstructorAnnotations([Audited])
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.ANNOTATION_TYPE)
@interface LedgerConstructor {}

@LedgerConstructor
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
@interface LedgerView {}

@Canvas
@LedgerView
class Summary {
    @Donor String region
    @From({ 'ledger@' + region }) String label
}

@CompileStatic
class Example {
    static void verify() {
        String input = new String('west')
        Summary summary = new Summary(input)
        assert summary.region.is(input)
        assert summary.label == 'ledger@west'
        def constructor = Summary.getConstructor(String)
        assert constructor.isAnnotationPresent(CanvasConstructor)
        assert constructor.getAnnotation(Audited).category() == 'ledger'
    }
}
```

Replacing `@LedgerView` with `@ConstructorAnnotations([Audited])`
requests the same constructor annotation directly. Each requested type is
added once as a declaration annotation, including when several paths in a convention reach the same
request. The intrinsic `@CanvasConstructor` is emitted first, followed by
direct requests and then depth-first convention requests. Convention
annotations at each step are visited by fully qualified name, and a request
list keeps its written order. A cycle that can reach a constructor metadata
declaration is a compile error at the applied convention.

A request supplies annotation class literals. Each annotation must allow
constructor declarations and provide defaults for all its members. An explicit
`@Target` must include `CONSTRUCTOR`. A `SOURCE` marker is discarded during
compilation, a `CLASS` marker is recorded in the class file, and a `RUNTIME`
marker is also visible through reflection. Frameworks decide which runtime
markers they recognize and whether different marker types can be used together.

For Guice 7, a convention can request `jakarta.inject.Inject` for constructor
selection. A qualifier such as `@PrimaryRegion` goes on the donor field and
uses `@CopyToDonorParameter` to reach its constructor parameter. Callers can
still use the ordinary typed constructor from Groovy or Java. A Guice module
can also bind an unmarked constructor explicitly with
`bind(ExplicitLedger.class).toConstructor(ExplicitLedger.class.getConstructor(Service.class, Region.class))`.
Look up the constructor during module setup and handle or declare
`NoSuchMethodException` there.

See [CanvasCompilerSpec](../../modules/projection-compiler/src/test/groovy/io/schelm/projection/compiler/CanvasCompilerSpec.groovy)
for the documentary scenario “a Canvas adds runtime constructor metadata supplied
by a convention”. The [finished-JAR consumer](constructor-annotations) compiles
the convention, Canvas and callers in separate stages and exercises the
Java, Groovy and Guice construction routes. The check covers compiler and
runtime behavior. Native IDE behavior requires separate verification.

To run just that consumer, use Java 21 and publish the Canvas artifacts into a
new isolated Maven repository.

```sh
repo=$(mktemp -d)
./gradlew "-Dmaven.repo.local=$repo" \
    :schelm-projection-runtime:publishToMavenLocal :schelm-projection-compiler:publishToMavenLocal
./gradlew -p integration/projection/constructor-annotations "-Dmaven.repo.local=$repo" \
    "-PschelmEngineVersion=$(./gradlew -q :printVersion)" clean check
```

## Finished Supplier and Application binding check

Use Java 21 and a new isolated Maven repository. Publish the Engine with the
Wrapper and assemble `:schelm-cli:shadowJar`. Into that same repository, publish
`publishToMavenLocal` from the exact
manifests checkout and `publishToMavenLocal` from
[`examples/reference-operator`](../../examples/reference-operator).
Use `-Dmaven.repo.local=/absolute/maven-repository` on every Wrapper command.
Export `ORG_GRADLE_PROJECT_schelmEngineVersion` and
`ORG_GRADLE_PROJECT_schelmManifestsVersion` from the two `:printVersion`
queries when staging the pair. On the Manifests publication command, pass
`-PschelmQualificationEngineVersion="$ORG_GRADLE_PROJECT_schelmEngineVersion"`
to select the staged Engine. Keep the exported versions for the independent
Operator and binding builds.

```sh
python3 integration/projection/binding/verify.py /absolute/maven-repository /absolute/new-results
```

The normal qualification runner calls this check with its finished CLI,
reference Operator ZIP and isolated publications. For a standalone replay
with a fully populated Gradle cache, pass `--offline`.

This check builds the Supplier JAR, then independently builds the Application
ZIP against that finished publication. It runs the executable CLI against the
original ZIPs and checkout Models. Its controls cover declaration ordering and
key identity, missing and ambiguous donor inputs, and explicit publication
versus local construction. It records the actual archives, lockfiles, runtime
metadata and CLI output. See the [RenderScript binding contract](../../modules/runtime/RENDER-EXECUTION.md#experimental-canvas-projections-in-renderscripts).
