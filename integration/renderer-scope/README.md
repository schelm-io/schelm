# Executable renderer scope probes

The full qualification invokes this independent build to exercise
runtime-compiled projection, Binding scope and regular Script render roots.

Run from the repository root with Java 21:

```sh
export JAVA_HOME="$(/usr/libexec/java_home -v 21)"
./integration/renderer-scope/gradlew \
  -p integration/renderer-scope check --console=plain
```

The build uses its Gradle Wrapper and pins
Groovy 5.1.3, SnakeYAML 2.4 and public KlumAST 4.3.0-rc.1. It has no Schelm
dependency or publication task and does not read or publish Schelm SNAPSHOTs.
After dependencies are provisioned, `--offline` can be added. A writable,
isolated Gradle cache can be supplied through GRADLE_USER_HOME.

## What check executes

| Task | Evidence | Boundary |
| --- | --- | --- |
| `probe` | 24 compiled/Adhoc × structural/text × 0/1/5 Topic × test/prod renders, plus the original negative and immutability assertions | Fixed portable report adapter, not a required generic core data format. |
| `bindingScopeProbe` | 16 asserted ordinary/DelegatingScript scope cases with real Klum types | Lexical aliases, Maps, local classes, DELEGATE_ONLY Binding lookup and delegate-property collisions. |
| `baseScriptProbe` | Six asserted BaseScript comparison cases | Historical DelegatingScript base refinement; not the selected script-wide execution model. |
| `renderRootProbe` | Seven asserted regular-Script render-root cases | Multiple target types, zero/five loop outputs, local Map/class projections and failure without publishing a partial in-memory collection. |

Gradle's `test` task has no test sources. Assertions run in these JavaExec probe
tasks, which are dependencies of `check`; do not report them as a JUnit total.

## Original projection/frontend fixture

The build compiles the host fixture and its compiled projection. The host then
runtime-compiles `fixtures/report.projection.groovy` and loads its real
LocalReport class. The checkout projection is not in Gradle source sets.
After building once, this older fixture can also be run without Gradle:

```sh
model=integration/renderer-scope
"$JAVA_HOME/bin/java" -cp "$(cat "$model/build/evidence/host-classpath.txt")" \
  designprobe.Probe "$PWD/$model" "$PWD/$model/build/direct-evidence"
```

Both projection paths produce the same frozen report. TopicView is a real
immutable typed view with explicit asData(). The two frontends build a fixed
Map/sequence tree or evaluate `report.yaml.gsp`. They share the report, not a
Schelm Application. JSON notation for nested text values delegates escaping
rather than manually joining unsafe YAML values.

The assertions cover parsed values against an independent oracle, nested
branches, explicit null/false/zero/empty structures, punctuated keys, Map order,
multiline strings, exact comment text/order/count, contract mismatches and
converter call-site/source/loop diagnostics. Inputs and their nested identities
remain unchanged, and repeated results are stable.

`build/evidence/` contains 24 YAML outputs, diagnostics and a host classpath.
The report schema, contract revision and recursive-freezing policy are specific
to this fixture.

## Script scope and render-root fixtures

The final exploratory sources are retained under `probes/`:

* [BindingProbe.groovy](probes/BindingProbe.groovy) runtime-compiles small real
  Klum SourceApp, Target and Child Schemas, then checks ordinary Script and
  DelegatingScript behavior. Typed local aliases, local Maps and local
  projection classes work in nested DELEGATE_ONLY closures. Unqualified
  Binding lookup or a bare property assignment is not lexical capture.
* [BaseScriptProbe.groovy](probes/BaseScriptProbe.groovy) shows explicit source
  lookup through a generic DelegatingScript base. It retains collision and
  wrong-type controls. The current design removes the need for script-wide
  Model delegation, so this is comparative evidence only.
* [RootRenderProbe.groovy](probes/RootRenderProbe.groovy) uses ordinary Script.
  Its experimental render(Class, Closure) invokes the generated public
  Create.With factory, completes that target and collects it in call order.
  Normal Script return values are ignored. A local source/view remains visible
  through nested Model closures without any Script-wide Builder delegate.

The task graph first creates the small schema classes in
`build/script-evidence/classes`; the later two JVMs consume them. Each task
emits its JSON results in `build/script-evidence/` along with its local script
fixtures. Source inputs remain unchanged. The 29 cases include ten/six,
four/two and five/two positive/expected-failure outcomes respectively.

The regular-Script probe publishes its collected **in-memory values** only
after the entire script succeeds. In the later-root failure case, one target
has completed but zero values are published. This is not filesystem staging,
crash recovery, rollback of arbitrary side effects or a security guarantee.

The wrapper is dynamic Groovy. It does not establish static Builder inference
or IDE completion for render(Class, Closure). The class argument must later
be connected deliberately to its generated Builder through GDSL, a checking
extension or typed indirection. No editor qualification is claimed.

During the original exploratory work, a supposed missing-property fixture
instead read a null target field, and a typed delegate collision encountered
a Builder wrapper rather than the completed source. Those observations are
retained as explicit failure controls; they are not hidden by broad success
assertions or described as KlumAST regressions.
