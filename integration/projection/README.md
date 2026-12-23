# Independent projection check

Run with a Java 21 JDK, Python 3 and the Engine Wrapper's Gradle dependencies
already cached. Pass a new absolute results directory.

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
    -Dmaven.repo.local=/absolute/results/maven verifyPlayground
```

The separate `verifyBindingPlayground` source set uses the finished Engine API
and Runtime alongside the generic projection artifacts. It compares two
Supplier entries with a real KlumAST-created Model, the ScHelm declaration
catalog, and a downstream Application entry. The generic consumer JVM retains
its projection-only dependency graph.

Normal qualification calls the consumer phase immediately after publishing the
Engine. To replay only that phase, supply the existing isolated Maven
repository and a new evidence directory. Pass the same Gradle flags as the
parent build, including `--offline` when appropriate.

```sh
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

## Finished Supplier and Application binding check

Use Java 21 and a new isolated Maven repository. Publish the Engine with the
Wrapper and assemble `:schelm-cli:shadowJar`. Into that same repository, publish
`publishToMavenLocal` from the exact
manifests checkout and `publishToMavenLocal` from
[`examples/reference-operator`](../../examples/reference-operator).
Use `-Dmaven.repo.local=/absolute/maven-repository` on every Wrapper command.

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
